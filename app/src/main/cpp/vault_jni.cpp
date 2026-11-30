#include "aes_gcm.hpp"
#include "anti_tamper.hpp"
#include "sha256.hpp"
#include "vault_secrets.h"

#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <jni.h>
#include <string>
#include <vector>
#include <zlib.h>

namespace {

constexpr uint32_t VAULT_MAGIC = 0x5A91C307u;
constexpr uint32_t VAULT_VERSION = 1u;
constexpr uint32_t MAX_ENTRIES = 4096u;
constexpr uint32_t MAX_ENC_LEN = 64u * 1024u * 1024u;
constexpr uint32_t MAX_RAW_LEN = 128u * 1024u * 1024u;
constexpr size_t HEADER_SIZE = 24u;
constexpr size_t TOC_ENTRY_SIZE = 48u;

inline uint32_t read_u32_le(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

inline uint64_t read_u64_le(const uint8_t* p) {
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) {
        v |= static_cast<uint64_t>(p[i]) << (8 * i);
    }
    return v;
}

inline void write_u64_le(uint8_t* p, uint64_t v) {
    for (int i = 0; i < 8; ++i) {
        p[i] = static_cast<uint8_t>((v >> (8 * i)) & 0xFFu);
    }
}

void reconstruct_master_key(
    const uint8_t pkg_digest[32],
    const uint8_t cert_mix[32],
    uint8_t tamper_poison,
    uint8_t key_out[32]
) {
    // Volatile barriers prevent compiler constant-folding of key shares into .rodata
    volatile uint8_t poison = tamper_poison;
    for (int i = 0; i < 32; ++i) {
        volatile uint8_t p = animvault::VAULT_PERM[i];
        uint8_t s0 = animvault::VAULT_S0[p];
        uint8_t s1 = animvault::VAULT_S1[p];
        uint8_t s2 = animvault::VAULT_S2[p];
        uint8_t s3 = animvault::VAULT_S3[p];
        uint8_t k = static_cast<uint8_t>(s0 ^ s1 ^ s2 ^ s3 ^ pkg_digest[i] ^ cert_mix[i] ^ poison);
#if defined(__aarch64__) || defined(__arm__) || defined(__x86_64__) || defined(__i386__)
        asm volatile("" : "+r"(k));
#endif
        key_out[i] = k;
    }
}

std::string to_lower_ascii(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (unsigned char c : s) {
        out.push_back(static_cast<char>(std::tolower(c)));
    }
    return out;
}

struct VaultTocMatch {
    bool found = false;
    uint64_t offset = 0;
    uint32_t enc_len = 0;
    uint32_t raw_len = 0;
};

VaultTocMatch find_toc_entry(AAsset* asset, const uint8_t entry_id[32]) {
    VaultTocMatch match;
    if (!asset) return match;

    off64_t asset_len = AAsset_getLength64(asset);
    if (asset_len < static_cast<off64_t>(HEADER_SIZE)) return match;

    uint8_t hdr[HEADER_SIZE];
    if (AAsset_seek64(asset, 0, SEEK_SET) < 0) return match;
    if (AAsset_read(asset, hdr, HEADER_SIZE) != static_cast<int>(HEADER_SIZE)) return match;

    uint32_t magic = read_u32_le(hdr);
    uint32_t version = read_u32_le(hdr + 4);
    uint32_t count = read_u32_le(hdr + 8);
    uint64_t build_id = read_u64_le(hdr + 16);

    if (magic != VAULT_MAGIC || version != VAULT_VERSION || build_id != animvault::VAULT_BUILD_ID) {
        return match;
    }
    if (count == 0 || count > MAX_ENTRIES) return match;

    uint64_t toc_bytes = static_cast<uint64_t>(count) * TOC_ENTRY_SIZE;
    if (static_cast<uint64_t>(asset_len) < HEADER_SIZE + toc_bytes) return match;

    std::vector<uint8_t> toc(toc_bytes);
    if (AAsset_read(asset, toc.data(), toc.size()) != static_cast<int>(toc.size())) {
        return match;
    }

    for (uint32_t i = 0; i < count; ++i) {
        const uint8_t* rec = toc.data() + i * TOC_ENTRY_SIZE;
        if (animvault::ct_memcmp(rec, entry_id, 32)) {
            uint64_t off = read_u64_le(rec + 32);
            uint32_t elen = read_u32_le(rec + 40);
            uint32_t rlen = read_u32_le(rec + 44);
            if (elen >= 28u && elen <= MAX_ENC_LEN && rlen <= MAX_RAW_LEN &&
                off >= HEADER_SIZE + toc_bytes &&
                off <= static_cast<uint64_t>(asset_len) &&
                static_cast<uint64_t>(elen) <= static_cast<uint64_t>(asset_len) - off) {
                match.found = true;
                match.offset = off;
                match.enc_len = elen;
                match.raw_len = rlen;
            }
            break;
        }
    }

    animvault::secure_zero(toc.data(), toc.size());
    return match;
}

bool jstring_to_std(JNIEnv* env, jstring jstr, std::string& out) {
    if (!jstr) return false;
    const char* utf = env->GetStringUTFChars(jstr, nullptr);
    if (!utf) return false;
    out.assign(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return !out.empty();
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ttt_companion_vrm_AnimVaultNative_nativeHasAnim(
    JNIEnv* env,
    jobject /* thiz */,
    jobject context,
    jobject asset_manager,
    jstring j_anim_name
) {
    if (!env || !context || !asset_manager || !j_anim_name) return JNI_FALSE;

    std::string anim_name;
    if (!jstring_to_std(env, j_anim_name, anim_name)) return JNI_FALSE;

    uint8_t pkg_digest[32];
    uint8_t cert_mix[32];
    uint8_t tamper_poison = 0;
    bool env_ok = animvault::compute_runtime_mix(
        env, context,
        animvault::VAULT_EXPECTED_PKG_SHA256,
        animvault::VAULT_CERT_CONFIGURED,
        animvault::VAULT_EXPECTED_CERT_SHA256,
        pkg_digest, cert_mix, tamper_poison
    );

    uint8_t master_key[32];
    reconstruct_master_key(pkg_digest, cert_mix, tamper_poison, master_key);
    animvault::secure_zero(pkg_digest, sizeof(pkg_digest));
    animvault::secure_zero(cert_mix, sizeof(cert_mix));

    if (!env_ok) {
        animvault::secure_zero(master_key, sizeof(master_key));
        return JNI_FALSE;
    }

    std::string tag_input = "anim:" + to_lower_ascii(anim_name);
    uint8_t entry_id[32];
    animvault::hmac_sha256(
        master_key, sizeof(master_key),
        reinterpret_cast<const uint8_t*>(tag_input.data()), tag_input.size(),
        entry_id
    );
    animvault::secure_zero(master_key, sizeof(master_key));

    AAssetManager* mgr = AAssetManager_fromJava(env, asset_manager);
    if (!mgr) return JNI_FALSE;

    AAsset* asset = AAssetManager_open(mgr, "v_data.bin", AASSET_MODE_RANDOM);
    if (!asset) return JNI_FALSE;

    VaultTocMatch match = find_toc_entry(asset, entry_id);
    AAsset_close(asset);
    animvault::secure_zero(entry_id, sizeof(entry_id));

    return match.found ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL
Java_com_ttt_companion_vrm_AnimVaultNative_nativeLoadAnim(
    JNIEnv* env,
    jobject /* thiz */,
    jobject context,
    jobject asset_manager,
    jstring j_anim_name
) {
    if (!env || !context || !asset_manager || !j_anim_name) return nullptr;

    std::string anim_name;
    if (!jstring_to_std(env, j_anim_name, anim_name)) return nullptr;

    uint8_t pkg_digest[32];
    uint8_t cert_mix[32];
    uint8_t tamper_poison = 0;
    bool env_ok = animvault::compute_runtime_mix(
        env, context,
        animvault::VAULT_EXPECTED_PKG_SHA256,
        animvault::VAULT_CERT_CONFIGURED,
        animvault::VAULT_EXPECTED_CERT_SHA256,
        pkg_digest, cert_mix, tamper_poison
    );

    uint8_t master_key[32];
    reconstruct_master_key(pkg_digest, cert_mix, tamper_poison, master_key);
    animvault::secure_zero(pkg_digest, sizeof(pkg_digest));
    animvault::secure_zero(cert_mix, sizeof(cert_mix));

    if (!env_ok) {
        animvault::secure_zero(master_key, sizeof(master_key));
        return nullptr;
    }

    std::string tag_input = "anim:" + to_lower_ascii(anim_name);
    uint8_t entry_id[32];
    animvault::hmac_sha256(
        master_key, sizeof(master_key),
        reinterpret_cast<const uint8_t*>(tag_input.data()), tag_input.size(),
        entry_id
    );

    AAssetManager* mgr = AAssetManager_fromJava(env, asset_manager);
    if (!mgr) {
        animvault::secure_zero(master_key, sizeof(master_key));
        animvault::secure_zero(entry_id, sizeof(entry_id));
        return nullptr;
    }

    AAsset* asset = AAssetManager_open(mgr, "v_data.bin", AASSET_MODE_RANDOM);
    if (!asset) {
        animvault::secure_zero(master_key, sizeof(master_key));
        animvault::secure_zero(entry_id, sizeof(entry_id));
        return nullptr;
    }

    VaultTocMatch match = find_toc_entry(asset, entry_id);
    if (!match.found) {
        AAsset_close(asset);
        animvault::secure_zero(master_key, sizeof(master_key));
        animvault::secure_zero(entry_id, sizeof(entry_id));
        return nullptr;
    }

    std::vector<uint8_t> chunk(match.enc_len);
    if (AAsset_seek64(asset, static_cast<off64_t>(match.offset), SEEK_SET) < 0 ||
        AAsset_read(asset, chunk.data(), chunk.size()) != static_cast<int>(chunk.size())) {
        AAsset_close(asset);
        animvault::secure_zero(chunk.data(), chunk.size());
        animvault::secure_zero(master_key, sizeof(master_key));
        animvault::secure_zero(entry_id, sizeof(entry_id));
        return nullptr;
    }
    AAsset_close(asset);

    const uint8_t* iv = chunk.data();
    size_t ct_len = match.enc_len - 28u;
    const uint8_t* ct = chunk.data() + 12u;
    const uint8_t* tag = chunk.data() + 12u + ct_len;

    uint8_t aad[40];
    std::memcpy(aad, entry_id, 32);
    write_u64_le(aad + 32, animvault::VAULT_BUILD_ID);

    std::vector<uint8_t> compressed(ct_len);
    bool dec_ok = animvault::aes256_gcm_decrypt(
        master_key, iv, aad, sizeof(aad), ct, ct_len, tag, compressed.data()
    );

    animvault::secure_zero(master_key, sizeof(master_key));
    animvault::secure_zero(entry_id, sizeof(entry_id));
    animvault::secure_zero(aad, sizeof(aad));
    animvault::secure_zero(chunk.data(), chunk.size());

    if (!dec_ok) {
        animvault::secure_zero(compressed.data(), compressed.size());
        return nullptr;
    }

    std::vector<uint8_t> raw(match.raw_len);
    uLongf dest_len = static_cast<uLongf>(match.raw_len);
    int zres = uncompress(raw.data(), &dest_len, compressed.data(), static_cast<uLong>(compressed.size()));
    animvault::secure_zero(compressed.data(), compressed.size());

    if (zres != Z_OK || dest_len != static_cast<uLongf>(match.raw_len)) {
        animvault::secure_zero(raw.data(), raw.size());
        return nullptr;
    }

    jbyteArray out_arr = env->NewByteArray(static_cast<jsize>(dest_len));
    if (out_arr) {
        env->SetByteArrayRegion(
            out_arr, 0, static_cast<jsize>(dest_len),
            reinterpret_cast<const jbyte*>(raw.data())
        );
    }
    animvault::secure_zero(raw.data(), raw.size());
    return out_arr;
}

} // extern "C"
