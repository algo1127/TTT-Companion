package com.ttt.companion.llm

enum class ComputeMode(
    val id: String,
    val displayName: String,
    val description: String,
    val computeUnitParam: String,
    val nGpuLayersParam: Int
) {
    CPU("cpu", "CPU", "Pure CPU execution", "cpu", 0),
    GPU("gpu", "GPU", "Full GPU offload", "gpu", -1),
    NPU("npu", "NPU", "Force Snapdragon NPU", "npu", -1),
    HYBRID("hybrid", "HYBRID", "HTP + CPU per-tensor fast path", "", -1);

    companion object {
        fun fromId(id: String): ComputeMode =
            entries.find { it.id.equals(id, ignoreCase = true) } ?: HYBRID
    }
}
