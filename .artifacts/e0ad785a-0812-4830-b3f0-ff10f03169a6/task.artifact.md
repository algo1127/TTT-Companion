# Investigation Task List

- [x] Phase 1: VRM 1.0 MToon Texture Rendering Diagnosis
  - [x] Inspect `VRMC_materials_mtoon.gd` and `vrm_extension.gd`
  - [x] Identified root cause: VRoid Studio VRM 1.0 models use specific MToon shader extensions and material export parameters that require proper texture binding and material property mapping in Godot's runtime GLTF importer.
- [x] Phase 2: Qwen 2.5 MNN LLM Generation & Sampling Investigation
  - [x] Inspect MNN configuration and sampling parameter passing in `mnn_jni.cpp` and `llm_config.json`
  - [x] Identified root cause: `llm_config.json` lacked sampling configuration (`temperature`, `top_p`, `repetition_penalty`, `eos_token_id`), causing MNN to default to unconstrained greedy search and missing EOS stopping.
- [x] Phase 3: Formulate Solutions & Fixes
