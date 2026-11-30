import groovy.json.JsonSlurper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import java.util.Locale
import java.util.Properties
import java.util.zip.Deflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.sqrt

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("org.jetbrains.kotlin.plugin.serialization")
    alias(libs.plugins.ksp)
}

abstract class PackAnimVaultTask : DefaultTask() {
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val proprietaryAnimDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val certSha256Hex: Property<String>

    @get:Input
    abstract val masterKeyHex: Property<String>

    @get:Input
    abstract val debugBuild: Property<Boolean>

    @get:OutputDirectory
    abstract val assetsOutputDir: DirectoryProperty

    @get:OutputDirectory
    abstract val cppOutputDir: DirectoryProperty

    private data class VaultEntry(
        val animKey: String,
        val entryId: ByteArray,
        val encryptedChunk: ByteArray,
        val rawSize: Int
    )

    private data class ParsedTrack(
        val nodeName: String,
        val trackType: Byte,
        val interpType: Byte,
        val times: FloatArray,
        val values: FloatArray
    )

    private data class ParsedAnim(
        val name: String,
        val length: Float,
        val loopMode: Byte,
        val tracks: List<ParsedTrack>
    )

    @TaskAction
    fun pack() {
        val assetsOutDir = assetsOutputDir.get().asFile
        val cppOutDir = cppOutputDir.get().asFile
        if (!assetsOutDir.exists() && !assetsOutDir.mkdirs()) {
            throw IOException("Cannot create assets output dir: $assetsOutDir")
        }
        if (!cppOutDir.exists() && !cppOutDir.mkdirs()) {
            throw IOException("Cannot create cpp output dir: $cppOutDir")
        }

        val rng = SecureRandom()
        val masterKey = resolveMasterKey(rng)
        val buildId = rng.nextLong()

        val pkgDigest = sha256(packageName.get().toByteArray(StandardCharsets.UTF_8))

        val certHexClean = certSha256Hex.get()
            .replace(":", "")
            .replace(" ", "")
            .trim()
            .lowercase(Locale.ROOT)
        val certConfigured = certHexClean.isNotEmpty()
        val certDigest = if (certConfigured) {
            hexToBytes(certHexClean).also {
                require(it.size == 32) { "vault.certSha256 must be a 64-char hex SHA-256 digest" }
            }
        } else {
            sha256("TTT_NO_CERT_PIN".toByteArray(StandardCharsets.UTF_8))
        }

        val animFiles = collectAnimFiles()
        val entries = ArrayList<VaultEntry>(animFiles.size)

        for (f in animFiles) {
            val animKey = f.nameWithoutExtension.lowercase(Locale.ROOT)
            val rawPayload = if (f.name.endsWith(".json", ignoreCase = true)) {
                Files.readAllBytes(f.toPath())
            } else {
                convertGlbToCustomTrackBinary(f, animKey)
            }
            val compressed = zlibCompress(rawPayload)

            val entryId = hmacSha256(masterKey, ("anim:$animKey").toByteArray(StandardCharsets.UTF_8))
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val aad = buildAad(entryId, buildId)
            val ciphertextAndTag = aesGcmEncrypt(masterKey, iv, aad, compressed)

            val chunk = ByteArray(iv.size + ciphertextAndTag.size)
            System.arraycopy(iv, 0, chunk, 0, iv.size)
            System.arraycopy(ciphertextAndTag, 0, chunk, iv.size, ciphertextAndTag.size)

            entries.add(VaultEntry(animKey, entryId, chunk, rawPayload.size))
        }

        val vaultFile = File(assetsOutDir, "v_data.bin")
        writeVaultContainer(vaultFile, buildId, entries)

        val headerFile = File(cppOutDir, "vault_secrets.h")
        writeSecretsHeader(headerFile, rng, masterKey, buildId, pkgDigest, certConfigured, certDigest)

        Arrays.fill(masterKey, 0.toByte())

        logger.lifecycle(
            "[AnimVault] Packed {} animation(s) into {} ({} bytes) [debug={}, certPinned={}]",
            entries.size,
            vaultFile.name,
            vaultFile.length(),
            debugBuild.get(),
            certConfigured
        )
    }

    private fun resolveMasterKey(rng: SecureRandom): ByteArray {
        val hex = masterKeyHex.get().replace(" ", "").trim()
        if (hex.isNotEmpty()) {
            return hexToBytes(hex).also {
                require(it.size == 32) { "vault.masterKeyHex must be 64 hex characters (32 bytes)" }
            }
        }
        return ByteArray(32).also { rng.nextBytes(it) }
    }

    private fun collectAnimFiles(): List<File> {
        if (!proprietaryAnimDir.isPresent) return emptyList()
        val dir = proprietaryAnimDir.get().asFile
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { _, name ->
            val lower = name.lowercase(Locale.ROOT)
            lower.endsWith(".glb") || lower.endsWith(".vrma") || lower.endsWith(".json")
        }?.sortedBy { it.name } ?: emptyList()
    }

    private fun convertGlbToCustomTrackBinary(file: File, fallbackStem: String): ByteArray {
        val glb = Files.readAllBytes(file.toPath())
        val buf = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN)
        if (glb.size < 12) throw IOException("Invalid GLB (too small): ${file.name}")

        val magic = buf.int
        val version = buf.int
        val totalLength = buf.int
        if (magic != 0x46546C67 || version != 2 || totalLength > glb.size) {
            throw IOException("Invalid GLB header in: ${file.name}")
        }

        var jsonBytes: ByteArray? = null
        var binBytes = ByteArray(0)

        while (buf.remaining() >= 8) {
            val chunkLen = buf.int
            val chunkType = buf.int
            if (chunkLen < 0 || chunkLen > buf.remaining()) {
                throw IOException("Corrupt GLB chunk in: ${file.name}")
            }
            val chunkData = ByteArray(chunkLen)
            buf.get(chunkData)
            if (chunkType == 0x4E4F534A) {
                jsonBytes = chunkData
            } else if (chunkType == 0x004E4942) {
                binBytes = chunkData
            }
        }

        val jBytes = jsonBytes ?: throw IOException("Missing JSON chunk in GLB: ${file.name}")
        @Suppress("UNCHECKED_CAST")
        val root = JsonSlurper().parseText(String(jBytes, StandardCharsets.UTF_8)) as Map<String, Any?>

        val nodes = listOfMaps(root["nodes"])
        val bufferViews = listOfMaps(root["bufferViews"])
        val accessors = listOfMaps(root["accessors"])
        val animations = listOfMaps(root["animations"])

        val vrmaBoneNames = HashMap<Int, String>()
        val extensions = asMap(root["extensions"])
        val vrma = asMap(extensions?.get("VRMC_vrm_animation"))
        val humanoid = asMap(vrma?.get("humanoid"))
        val humanBones = asMap(humanoid?.get("humanBones"))
        humanBones?.forEach { (boneKey, v) ->
            val boneInfo = asMap(v)
            val nodeNum = boneInfo?.get("node") as? Number
            if (nodeNum != null) {
                vrmaBoneNames[nodeNum.toInt()] = boneKey.replaceFirstChar { it.uppercaseChar() }
            }
        }

        val nodeNames = Array(nodes.size) { "" }
        val nodeRests = Array(nodes.size) { FloatArray(12) }
        val referencedNodes = LinkedHashSet<Int>()

        for (i in nodes.indices) {
            val node = nodes[i]
            val name = vrmaBoneNames[i]?.takeIf { it.isNotEmpty() }
                ?: node["name"]?.toString()
                ?: "node_$i"
            nodeNames[i] = name
            nodeRests[i] = extractNodeRestTransform3D(node)
            if (name.lowercase(Locale.ROOT).contains("hips")) {
                referencedNodes.add(i)
            }
        }

        val parsedAnims = ArrayList<ParsedAnim>()
        for (aIdx in animations.indices) {
            val animMap = animations[aIdx]
            val rawName = animMap["name"]?.toString()?.trim().orEmpty()
            val animName = if (rawName.isNotEmpty()) {
                rawName
            } else if (animations.size == 1) {
                fallbackStem
            } else {
                "${fallbackStem}_$aIdx"
            }

            val samplers = listOfMaps(animMap["samplers"])
            val channels = listOfMaps(animMap["channels"])
            val tracks = ArrayList<ParsedTrack>()
            var maxTime = 0f

            for (ch in channels) {
                val target = asMap(ch["target"]) ?: continue
                val nodeNum = target["node"] as? Number ?: continue
                val nodeIdx = nodeNum.toInt()
                if (nodeIdx !in nodes.indices) continue

                val path = target["path"]?.toString().orEmpty()
                val trackType: Byte
                val expectedComps: Int
                when (path) {
                    "translation" -> {
                        trackType = 0
                        expectedComps = 3
                    }
                    "rotation" -> {
                        trackType = 1
                        expectedComps = 4
                    }
                    else -> continue
                }

                val samplerIdx = (ch["sampler"] as? Number)?.toInt() ?: continue
                if (samplerIdx !in samplers.indices) continue
                val sampler = samplers[samplerIdx]

                val inputAccIdx = (sampler["input"] as Number).toInt()
                val outputAccIdx = (sampler["output"] as Number).toInt()
                val interpStr = sampler["interpolation"]?.toString() ?: "LINEAR"

                val times = readAccessorFloats(accessors, bufferViews, binBytes, inputAccIdx, 1)
                val rawValues = readAccessorFloats(accessors, bufferViews, binBytes, outputAccIdx, expectedComps)

                val isCubicSpline = interpStr == "CUBICSPLINE"
                val interpType: Byte = if (interpStr == "STEP") 0 else 1

                val keyCount = times.size
                if (keyCount == 0) continue

                val values = FloatArray(keyCount * expectedComps)
                for (k in 0 until keyCount) {
                    if (times[k] > maxTime) maxTime = times[k]
                    val srcBase = if (isCubicSpline) (3 * k + 1) * expectedComps else k * expectedComps
                    val dstBase = k * expectedComps
                    for (c in 0 until expectedComps) {
                        values[dstBase + c] = rawValues[srcBase + c]
                    }
                    if (trackType.toInt() == 1) {
                        val x = values[dstBase]
                        val y = values[dstBase + 1]
                        val z = values[dstBase + 2]
                        val w = values[dstBase + 3]
                        val len = sqrt(x * x + y * y + z * z + w * w)
                        if (len > 1e-6f) {
                            values[dstBase] = x / len
                            values[dstBase + 1] = y / len
                            values[dstBase + 2] = z / len
                            values[dstBase + 3] = w / len
                        } else {
                            values[dstBase] = 0f
                            values[dstBase + 1] = 0f
                            values[dstBase + 2] = 0f
                            values[dstBase + 3] = 1f
                        }
                    }
                }

                referencedNodes.add(nodeIdx)
                tracks.add(ParsedTrack(nodeNames[nodeIdx], trackType, interpType, times, values))
            }

            if (tracks.isNotEmpty()) {
                parsedAnims.add(ParsedAnim(animName, maxTime, 1, tracks))
            }
        }

        val out = ByteArrayOutputStream(65536)
        writeU32(out, 1) // track payload version

        writeU16(out, referencedNodes.size)
        for (nodeIdx in referencedNodes) {
            writeStr16(out, nodeNames[nodeIdx])
            for (v in nodeRests[nodeIdx]) writeF32(out, v)
        }

        writeU16(out, parsedAnims.size)
        for (anim in parsedAnims) {
            writeStr16(out, anim.name)
            writeF32(out, anim.length)
            out.write(anim.loopMode.toInt())
            writeU16(out, anim.tracks.size)
            for (tr in anim.tracks) {
                writeStr16(out, tr.nodeName)
                out.write(tr.trackType.toInt())
                out.write(tr.interpType.toInt())
                val keyCount = tr.times.size
                writeU32(out, keyCount)
                val comps = if (tr.trackType.toInt() == 0) 3 else 4
                for (k in 0 until keyCount) {
                    writeF32(out, tr.times[k])
                    val base = k * comps
                    for (c in 0 until comps) writeF32(out, tr.values[base + c])
                }
            }
        }
        return out.toByteArray()
    }

    private fun extractNodeRestTransform3D(node: Map<String, Any?>): FloatArray {
        val mList = node["matrix"] as? List<*>
        if (mList != null && mList.size == 16) {
            val m = FloatArray(16) { (mList[it] as Number).toFloat() }
            return floatArrayOf(
                m[0], m[1], m[2],
                m[4], m[5], m[6],
                m[8], m[9], m[10],
                m[12], m[13], m[14]
            )
        }

        val t = node["translation"] as? List<*>
        val tx = (t?.getOrNull(0) as? Number)?.toFloat() ?: 0f
        val ty = (t?.getOrNull(1) as? Number)?.toFloat() ?: 0f
        val tz = (t?.getOrNull(2) as? Number)?.toFloat() ?: 0f

        val r = node["rotation"] as? List<*>
        val qx = (r?.getOrNull(0) as? Number)?.toFloat() ?: 0f
        val qy = (r?.getOrNull(1) as? Number)?.toFloat() ?: 0f
        val qz = (r?.getOrNull(2) as? Number)?.toFloat() ?: 0f
        val qw = (r?.getOrNull(3) as? Number)?.toFloat() ?: 1f

        val s = node["scale"] as? List<*>
        val sx = (s?.getOrNull(0) as? Number)?.toFloat() ?: 1f
        val sy = (s?.getOrNull(1) as? Number)?.toFloat() ?: 1f
        val sz = (s?.getOrNull(2) as? Number)?.toFloat() ?: 1f

        val xx = qx * qx
        val yy = qy * qy
        val zz = qz * qz
        val xy = qx * qy
        val xz = qx * qz
        val yz = qy * qz
        val wx = qw * qx
        val wy = qw * qy
        val wz = qw * qz

        return floatArrayOf(
            (1f - 2f * (yy + zz)) * sx, (2f * (xy + wz)) * sx, (2f * (xz - wy)) * sx,
            (2f * (xy - wz)) * sy, (1f - 2f * (xx + zz)) * sy, (2f * (yz + wx)) * sy,
            (2f * (xz + wy)) * sz, (2f * (yz - wx)) * sz, (1f - 2f * (xx + yy)) * sz,
            tx, ty, tz
        )
    }

    private fun readAccessorFloats(
        accessors: List<Map<String, Any?>>,
        bufferViews: List<Map<String, Any?>>,
        binBytes: ByteArray,
        accessorIdx: Int,
        expectedComps: Int
    ): FloatArray {
        val acc = accessors[accessorIdx]
        val count = (acc["count"] as Number).toInt()
        val compType = (acc["componentType"] as Number).toInt()
        val accOffset = (acc["byteOffset"] as? Number)?.toInt() ?: 0
        val normalized = acc["normalized"] == true

        val bvIdxNum = acc["bufferView"] as? Number ?: return FloatArray(count * expectedComps)
        val bv = bufferViews[bvIdxNum.toInt()]
        val bvOffset = (bv["byteOffset"] as? Number)?.toInt() ?: 0

        val compBytes = when (compType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            5126 -> 4
            else -> throw IOException("Unsupported glTF accessor componentType: $compType")
        }
        val stride = (bv["byteStride"] as? Number)?.toInt() ?: (expectedComps * compBytes)
        val bb = ByteBuffer.wrap(binBytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(count * expectedComps)
        val base = bvOffset + accOffset

        for (i in 0 until count) {
            val elemStart = base + i * stride
            for (c in 0 until expectedComps) {
                val pos = elemStart + c * compBytes
                val v = when (compType) {
                    5126 -> bb.getFloat(pos)
                    5120 -> {
                        val b = bb.get(pos)
                        if (normalized) max(b / 127.0f, -1.0f) else b.toFloat()
                    }
                    5121 -> {
                        val ub = bb.get(pos).toInt() and 0xFF
                        if (normalized) ub / 255.0f else ub.toFloat()
                    }
                    5122 -> {
                        val s = bb.getShort(pos)
                        if (normalized) max(s / 32767.0f, -1.0f) else s.toFloat()
                    }
                    5123 -> {
                        val us = bb.getShort(pos).toInt() and 0xFFFF
                        if (normalized) us / 65535.0f else us.toFloat()
                    }
                    else -> 0f
                }
                out[i * expectedComps + c] = v
            }
        }
        return out
    }

    private fun writeVaultContainer(outFile: File, buildId: Long, entries: List<VaultEntry>) {
        val headerSize = 24
        val tocEntrySize = 48
        val dataOffset = headerSize.toLong() + entries.size.toLong() * tocEntrySize.toLong()

        val out = ByteArrayOutputStream()
        writeU32(out, 0x5A91C307)
        writeU32(out, 1)
        writeU32(out, entries.size)
        writeU32(out, 0)
        writeU64(out, buildId)

        var cursor = dataOffset
        for (e in entries) {
            out.write(e.entryId)
            writeU64(out, cursor)
            writeU32(out, e.encryptedChunk.size)
            writeU32(out, e.rawSize)
            cursor += e.encryptedChunk.size.toLong()
        }
        for (e in entries) out.write(e.encryptedChunk)
        Files.write(outFile.toPath(), out.toByteArray())
    }

    private fun writeSecretsHeader(
        headerFile: File,
        rng: SecureRandom,
        masterKey: ByteArray,
        buildId: Long,
        pkgDigest: ByteArray,
        certConfigured: Boolean,
        certDigest: ByteArray
    ) {
        val perm = (0 until 32).toMutableList().apply { shuffle(rng) }
        val s0 = ByteArray(32).also { rng.nextBytes(it) }
        val s1 = ByteArray(32).also { rng.nextBytes(it) }
        val s2 = ByteArray(32).also { rng.nextBytes(it) }
        val s3 = ByteArray(32)

        for (i in 0 until 32) {
            val p = perm[i]
            val k = masterKey[i].toInt() and 0xFF
            val mask = (pkgDigest[i].toInt() and 0xFF) xor (certDigest[i].toInt() and 0xFF)
            s3[p] = (k xor (s0[p].toInt() and 0xFF) xor (s1[p].toInt() and 0xFF) xor (s2[p].toInt() and 0xFF) xor mask).toByte()
        }

        val sb = StringBuilder()
        sb.append("// AUTO-GENERATED BY PackAnimVaultTask — DO NOT EDIT OR COMMIT\n")
        sb.append("#pragma once\n#include <cstdint>\n\nnamespace animvault {\n\n")
        sb.append(String.format(Locale.ROOT, "static constexpr uint64_t VAULT_BUILD_ID = 0x%016XULL;\n", buildId))
        sb.append(String.format(Locale.ROOT, "static constexpr int VAULT_CERT_CONFIGURED = %d;\n\n", if (certConfigured) 1 else 0))
        appendByteArray(sb, "VAULT_EXPECTED_PKG_SHA256", pkgDigest)
        appendByteArray(sb, "VAULT_EXPECTED_CERT_SHA256", certDigest)
        appendIntArray(sb, "VAULT_PERM", perm)
        appendByteArray(sb, "VAULT_S0", s0)
        appendByteArray(sb, "VAULT_S1", s1)
        appendByteArray(sb, "VAULT_S2", s2)
        appendByteArray(sb, "VAULT_S3", s3)
        sb.append("\n} // namespace animvault\n")
        Files.write(headerFile.toPath(), sb.toString().toByteArray(StandardCharsets.UTF_8))
    }

    private fun appendByteArray(sb: StringBuilder, name: String, data: ByteArray) {
        sb.append("static constexpr uint8_t ").append(name).append("[").append(data.size).append("] = {")
        for (i in data.indices) {
            if (i % 16 == 0) sb.append("\n    ")
            sb.append(String.format(Locale.ROOT, "0x%02X", data[i].toInt() and 0xFF))
            if (i + 1 < data.size) sb.append(", ")
        }
        sb.append("\n};\n")
    }

    private fun appendIntArray(sb: StringBuilder, name: String, data: List<Int>) {
        sb.append("static constexpr uint8_t ").append(name).append("[").append(data.size).append("] = {")
        for (i in data.indices) {
            if (i % 16 == 0) sb.append("\n    ")
            sb.append(data[i])
            if (i + 1 < data.size) sb.append(", ")
        }
        sb.append("\n};\n")
    }

    private fun buildAad(entryId: ByteArray, buildId: Long): ByteArray =
        ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).put(entryId).putLong(buildId).array()

    private fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private fun zlibCompress(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream(data.size)
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun writeU64(out: ByteArrayOutputStream, v: Long) {
        for (i in 0 until 8) out.write(((v ushr (8 * i)) and 0xFFL).toInt())
    }

    private fun writeF32(out: ByteArrayOutputStream, f: Float) = writeU32(out, f.toRawBits())

    private fun writeStr16(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        writeU16(out, bytes.size)
        out.write(bytes)
    }

    @Suppress("UNCHECKED_CAST")
    private fun asMap(obj: Any?): Map<String, Any?>? = obj as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun listOfMaps(obj: Any?): List<Map<String, Any?>> =
        (obj as? List<*>)?.mapNotNull { it as? Map<String, Any?> } ?: emptyList()
}

val vaultProps = Properties().apply {
    val lp = rootProject.file("local.properties")
    if (lp.exists()) lp.inputStream().use { load(it) }
    val vp = rootProject.file("vault.properties")
    if (vp.exists()) vp.inputStream().use { load(it) }
}

fun vaultProp(key: String): String =
    (project.findProperty(key) as? String)
        ?: vaultProps.getProperty(key)
        ?: ""

val debugVaultAssetsDir = layout.buildDirectory.dir("generated/vault/debug/assets")
val debugVaultCppDir = layout.buildDirectory.dir("generated/vault/debug/cpp")
val releaseVaultAssetsDir = layout.buildDirectory.dir("generated/vault/release/assets")
val releaseVaultCppDir = layout.buildDirectory.dir("generated/vault/release/cpp")

android {
    namespace = "com.ttt.companion"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ttt.companion"
        minSdk = 27
        targetSdk = 36
        versionCode = 5
        versionName = "2026-11-17D"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        debug {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DVAULT_DEBUG_BUILD=1",
                        "-DVAULT_GENERATED_DIR=${debugVaultCppDir.get().asFile.absolutePath.replace("\\", "/")}"
                    )
                }
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DVAULT_DEBUG_BUILD=0",
                        "-DVAULT_GENERATED_DIR=${releaseVaultCppDir.get().asFile.absolutePath.replace("\\", "/")}"
                    )
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }
    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    androidResources {
        noCompress += listOf("pck", "gdscript", "gdc", "gd", "tscn", "gdshader", "godot", "vrm", "bin")
    }

    @Suppress("DEPRECATION")
    aaptOptions {
        ignoreAssetsPattern = "!.svn:!.git:!.gitignore:!.ds_store:!*.scc:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

val proprietaryAnimSourceDir = rootProject.layout.projectDirectory.dir("proprietary_assets/anim")

val packDebugAnimVault = tasks.register<PackAnimVaultTask>("packDebugAnimVault") {
    if (proprietaryAnimSourceDir.asFile.exists()) {
        proprietaryAnimDir.set(proprietaryAnimSourceDir)
    }
    packageName.set("com.ttt.companion")
    certSha256Hex.set("")
    masterKeyHex.set(vaultProp("vault.debugMasterKeyHex"))
    debugBuild.set(true)
    assetsOutputDir.set(debugVaultAssetsDir)
    cppOutputDir.set(debugVaultCppDir)
}

val packReleaseAnimVault = tasks.register<PackAnimVaultTask>("packReleaseAnimVault") {
    if (proprietaryAnimSourceDir.asFile.exists()) {
        proprietaryAnimDir.set(proprietaryAnimSourceDir)
    }
    packageName.set("com.ttt.companion")
    certSha256Hex.set(vaultProp("vault.certSha256"))
    masterKeyHex.set(vaultProp("vault.masterKeyHex"))
    debugBuild.set(false)
    assetsOutputDir.set(releaseVaultAssetsDir)
    cppOutputDir.set(releaseVaultCppDir)
    outputs.upToDateWhen { false }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            packDebugAnimVault,
            PackAnimVaultTask::assetsOutputDir
        )
    }
    onVariants(selector().withBuildType("release")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            packReleaseAnimVault,
            PackAnimVaultTask::assetsOutputDir
        )
    }
}

tasks.configureEach {
    if (name != "packDebugAnimVault" && name.contains("Debug") &&
        (name.contains("CMake") || name.contains("ExternalNative") || name.contains("JsonModel"))
    ) {
        dependsOn(packDebugAnimVault)
    }
    if (name != "packReleaseAnimVault" &&
        (name.contains("Release") || name.contains("RelWithDebInfo")) &&
        (name.contains("CMake") || name.contains("ExternalNative") || name.contains("JsonModel"))
    ) {
        dependsOn(packReleaseAnimVault)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.commons.compress)
    debugImplementation("org.godotengine:godot-debug:4.7.2.stable")
    releaseImplementation("org.godotengine:godot:4.7.2.stable")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Other
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("io.github.ljcamargo:llamacpp-kotlin:0.4.0")
    implementation("com.github.k2-fsa:sherpa-onnx:v1.13.0")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.qualcomm.qti:geniex-android:0.4.0")



    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)


    implementation("androidx.room:room-runtime:2.7.0-alpha11")
    implementation("androidx.room:room-ktx:2.7.0-alpha11")
    ksp("androidx.room:room-compiler:2.7.0-alpha11")

}