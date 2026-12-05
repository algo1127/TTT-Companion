extends Node3D

var avatar = null
var extensions_registered = false
var is_camera_locked = false
var pending_anim_path = ""

var cam_pivot: Node3D
var camera: Camera3D
var target_rotation = Vector3.ZERO
var current_rotation = Vector3.ZERO
var zoom_distance = 1.3

# Tracking variables for character focusing
var skeleton_node: Skeleton3D = null
var hips_bone_idx = -1

# Blinking logic variables
var blink_timer = 0.0
var next_blink_time = 3.0
var blink_duration = 0.15
var is_blinking = false
var blink_value = 0.0
var blink_shapes = [] # Array of { "mesh": MeshInstance3D, "idx": int }

# --- Microexpression Engine Variables ---
var expression_shapes = {
	"happy": [],
	"angry": [],
	"sad": [],
	"surprised": [],
	"smug": [],
	"annoyed": [],
	"thinking": [],
	"wink": [],
	"blush": [],
	"pout": [],
	"relaxed": []
}

var active_expressions = {} # key: String -> Dictionary
var is_generating_active = false
var thinking_blend_weight = 0.0

func _ready():
	print("[Godot] main.gd _ready")

	# ISSUE 1 FIX: Force 8-bone skinning weights at runtime
	# This override ensures VRM models don't explode when project.godot is ignored.
	ProjectSettings.set_setting("rendering/mesh_storage/skinning/max_blend_weights", 8)

	# Fix orientation constant (SCREEN_PORTRAIT is the correct 4.x member)
	DisplayServer.screen_set_orientation(DisplayServer.SCREEN_PORTRAIT)

	setup_scene()

	if not extensions_registered:
		_register_vrm_extensions()
		extensions_registered = true

	if Engine.has_singleton("GodotVrmPlugin"):
		var plugin = Engine.get_singleton("GodotVrmPlugin")
		plugin.connect("load_vrm_requested", _on_load_vrm_requested)
		plugin.connect("load_anim_requested", _on_load_anim_requested)
		plugin.connect("speaking_changed", _on_speaking_changed)
		plugin.connect("audio_amplitude_changed", _on_audio_amplitude_changed)
		plugin.connect("camera_lock_changed", _on_camera_lock_changed)
		plugin.connect("camera_init_requested", _on_camera_init_requested)
		plugin.connect("brightness_changed", _on_brightness_changed)
		plugin.connect("fps_limit_requested", _on_fps_limit_requested)
		plugin.connect("expression_requested", _on_expression_requested)
		plugin.connect("generating_changed", _on_generating_changed)
		print("[Godot] Connected to GodotVrmPlugin")

func _on_generating_changed(generating: bool):
	print("[Godot] generating_changed: ", generating)
	is_generating_active = generating

func _on_expression_requested(expr_name: String, weight: float, duration: float):
	var key = expr_name.to_lower().strip_edges()
	print("[Godot] expression_requested: ", key, " (weight: ", weight, ", duration: ", duration, "s)")

	if key == "neutral" or key == "reset":
		for k in active_expressions.keys():
			active_expressions[k]["target_weight"] = 0.0
			active_expressions[k]["decay"] = 0.3
			active_expressions[k]["elapsed"] = max(0.0, active_expressions[k]["duration"] - 0.3)
		return

	# Alias normalization
	if key == "smile" or key == "joy": key = "happy"
	elif key == "anger": key = "angry"
	elif key == "sorrow": key = "sad"
	elif key == "shocked": key = "surprised"
	elif key == "smirk": key = "smug"
	elif key == "skeptical" or key == "doubt": key = "thinking"
	elif key == "flustered": key = "blush"
	elif key == "pouting": key = "pout"

	var attack = min(0.25, duration * 0.2)
	var decay = min(0.5, duration * 0.3)
	if duration <= 0.0:
		duration = 2.0

	active_expressions[key] = {
		"target_weight": clamp(weight, 0.0, 1.0),
		"duration": duration,
		"elapsed": 0.0,
		"attack": attack,
		"decay": decay,
		"current_weight": 0.0
	}

func _on_fps_limit_requested(fps: int):
	Engine.max_fps = fps

func _setup_vrma_scene_retarget(vrma_scene: Node, state: GLTFState) -> bool:
	if not avatar or not vrma_scene or not state: return false

	var old_vrma = avatar.get_node_or_null("ActiveVRMAScene")
	if old_vrma: old_vrma.queue_free()

	vrma_scene.name = "ActiveVRMAScene"
	avatar.add_child(vrma_scene)

	var target_skel = _find_skeleton(avatar)
	var anim_player = _find_animation_player(vrma_scene)

	if target_skel:
		var json: Dictionary = state.get_json()
		var human_bones: Dictionary = json.get("extensions", {}).get("VRMC_vrm_animation", {}).get("humanoid", {}).get("humanBones", {})
		var nodes_arr: Array = json.get("nodes", [])

		var vrma_skel := Skeleton3D.new()
		vrma_skel.name = "VRMAVirtualSkeleton"
		vrma_scene.add_child(vrma_skel)

		var bone_node_pairs: Array = []

		for vrm_bone_key in human_bones.keys():
			var node_idx: int = int(human_bones[vrm_bone_key].get("node", -1))
			if node_idx >= 0 and node_idx < nodes_arr.size():
				var raw_name: String = nodes_arr[node_idx].get("name", "")
				var godot_bone_name: String = vrm_bone_key.left(1).to_upper() + vrm_bone_key.substr(1)
				var bone_node: Node3D = vrma_scene.find_child(raw_name, true, false) as Node3D
				if bone_node:
					var b_idx: int = vrma_skel.add_bone(godot_bone_name)
					vrma_skel.set_bone_rest(b_idx, bone_node.transform)
					bone_node_pairs.append({ "bone_idx": b_idx, "node": bone_node, "parent_raw": bone_node.get_parent() })

		for pair in bone_node_pairs:
			var p_node = pair["parent_raw"]
			if p_node and p_node is Node3D:
				for other in bone_node_pairs:
					if other["node"] == p_node:
						vrma_skel.set_bone_parent(pair["bone_idx"], other["bone_idx"])
						break

		vrma_skel.set_meta("bone_node_pairs", bone_node_pairs)
		vrma_skel.set_meta("target_skel", target_skel)
		print("[Godot] VRMAVirtualSkeleton ready with ", bone_node_pairs.size(), " bones")

	var avatar_anim = _find_animation_player(avatar)
	if avatar_anim:
		avatar_anim.stop()
		for lib_name in avatar_anim.get_animation_library_list():
			avatar_anim.remove_animation_library(lib_name)

	if anim_player:
		var anims = anim_player.get_animation_list()
		if anims.size() > 0:
			var anim_name = anims[0]
			for n in anims:
				if n.to_lower().contains("idle") or n.to_lower().contains("idle_1") or n.to_lower().contains("pose"):
					anim_name = n
					break
			var anim = anim_player.get_animation(anim_name)
			if anim:
				anim.loop_mode = Animation.LOOP_LINEAR
				anim_player.play(anim_name)
				print("[Godot] Successfully playing virtual skeleton animation: ", anim_name)
				return true
	return false

func _on_load_anim_requested(path: String):
	print("[Godot] load_anim_requested: ", path)
	if not avatar:
		print("[Godot] Avatar not ready, storing animation path as pending: ", path)
		pending_anim_path = path
		return

	var VRMLoaderScript = load("res://addons/vrm/vrm_loader.gd")
	var vrm_loader = VRMLoaderScript.new()
	var lib: AnimationLibrary = null

	if path.begins_with("vault://"):
		var anim_key = path.substr(8)
		if Engine.has_singleton("GodotVrmPlugin"):
			var plugin = Engine.get_singleton("GodotVrmPlugin")
			var bytes: PackedByteArray = plugin.fetchVaultAnim(anim_key)
			if not bytes.is_empty():
				if bytes.size() >= 4 and bytes[0] == 103 and bytes[1] == 108 and bytes[2] == 84 and bytes[3] == 70:
					var result = vrm_loader.load_vrma_scene_from_vault_bytes(bytes)
					bytes.clear()
					if result.size() >= 2:
						if _setup_vrma_scene_retarget(result[0], result[1]):
							return
				else:
					lib = vrm_loader.load_vault_anim_from_bytes(bytes)
					bytes.clear()
	elif path.to_lower().ends_with(".json"):
		var resolved_path = _resolve_path(path)
		var target_path = resolved_path if FileAccess.file_exists(resolved_path) else path
		if not FileAccess.file_exists(target_path):
			print("Error: Target JSON pose file path not found: ", path)
			return
		lib = vrm_loader.load_json_anim_from_path(target_path)
	else:
		var resolved_path = _resolve_path(path)
		var target_path = resolved_path if FileAccess.file_exists(resolved_path) else path
		if not FileAccess.file_exists(target_path):
			print("Error: Target VRMA file path not found: ", path)
			return

		var doc := GLTFDocument.new()
		var state := GLTFState.new()
		state.handle_binary_image = GLTFState.HANDLE_BINARY_EMBED_AS_UNCOMPRESSED
		if doc.append_from_file(target_path, state, 0) == OK:
			var vrma_scene = doc.generate_scene(state)
			if vrma_scene:
				if _setup_vrma_scene_retarget(vrma_scene, state):
					return

		lib = vrm_loader.load_vrma_from_path(target_path)

		lib = vrm_loader.load_vrma_from_path(target_path)

	if lib == null:
		print("Error: Failed to load animation library.")
		return

	# Check if this is a Unity HumanPose that should be applied directly to the skeleton
	if lib.has_meta("_unity_pose"):
		var pose_data: Dictionary = lib.get_meta("_unity_pose")
		var skeleton = _find_skeleton(avatar)
		if skeleton:
			var muscles: Array = pose_data.get("muscles", [])
			var bp = pose_data.get("bodyPosition", {})
			var br = pose_data.get("bodyRotation", {})
			var body_pos := Vector3(float(bp.get("x",0.0)), float(bp.get("y",1.0)), float(bp.get("z",0.0)))
			var body_rot := Quaternion(float(br.get("x",0.0)), float(br.get("y",0.0)), float(br.get("z",0.0)), float(br.get("w",1.0)))
			# Reuse the already-loaded vrm_loader instance - no new var needed
			vrm_loader.apply_unity_pose_to_skeleton(muscles, body_pos, body_rot, skeleton)
			print("[Godot] Applied Unity HumanPose directly to skeleton")
		else:
			print("Error: No skeleton found for Unity pose application")
		return

	var anim_player: AnimationPlayer = _find_animation_player(avatar)
	if anim_player == null:
		print("[Godot] AnimationPlayer not found on avatar, creating one.")
		anim_player = AnimationPlayer.new()
		avatar.add_child(anim_player)
		# Set root node to parent of skeleton (usually the avatar itself)
		anim_player.root_node = anim_player.get_path_to(avatar)
	else:
		print("[Godot] AnimationPlayer found on avatar at: ", anim_player.get_path())
		# FIX: Ensure the root node is correctly set to the avatar root for imported scenes
		var current_root = anim_player.get_node_or_null(anim_player.root_node)
		if not current_root or current_root != avatar:
			anim_player.root_node = anim_player.get_path_to(avatar)

	# Clean old library if exists
	if anim_player.has_animation_library("vrma"):
		anim_player.remove_animation_library("vrma")

	# Retarget tracks to the actual skeleton name in the loaded avatar
	var skeleton = _find_skeleton(avatar)
	if skeleton:
		# Pass anim_player and last_rests so the loader can calculate the correct relative path and rest poses
		vrm_loader.retarget_to_skeleton(lib, skeleton, anim_player, vrm_loader.last_rests)
	else:
		print("Warning: No skeleton found in avatar, tracks might not resolve.")

	anim_player.add_animation_library("vrma", lib)
	print("[Godot] Animation library added. Animations: ", lib.get_animation_list())

	var anim_names = lib.get_animation_list()
	if anim_names.size() > 0:
		var anim_to_play = "vrma/" + anim_names[0]

		# If there are multiple, look for "idle" specifically
		for n in anim_names:
			if n.to_lower().contains("idle"):
				anim_to_play = "vrma/" + n
				break

		var anim = anim_player.get_animation(anim_to_play)
		if anim:
			anim.loop_mode = Animation.LOOP_LINEAR
			anim_player.play(anim_to_play)
			print("[Godot] Successfully playing animation: ", anim_to_play)
		else:
			print("Error: Animation found but could not be played: ", anim_to_play)
	else:
		print("Error: No animations found in the library.")

func _find_animation_player(node: Node) -> AnimationPlayer:
	if node is AnimationPlayer:
		return node
	for child in node.get_children():
		var found = _find_animation_player(child)
		if found:
			return found
	return null

func _on_camera_init_requested(rx: float, ry: float, zoom: float):
	print("[Godot] camera_init_requested: R(", rx, ",", ry, ") Z(", zoom, ")")
	target_rotation.x = rx
	target_rotation.y = ry
	zoom_distance = zoom
	current_rotation = target_rotation
	if cam_pivot:
		cam_pivot.rotation.x = rx
		cam_pivot.rotation.y = ry
	if camera:
		camera.position.z = zoom

func _on_camera_lock_changed(locked: bool):
	print("[Godot] camera_lock_changed: ", locked)
	is_camera_locked = locked

func _register_vrm_extensions():
	# ISSUE 2 FIX: Register ALL V-Sekai extensions for runtime GLTFDocument load
	var vrm_ext = load("res://addons/vrm/vrm_extension.gd")
	var vrmc_vrm = load("res://addons/vrm/1.0/VRMC_vrm.gd")
	var mtoon = load("res://addons/vrm/1.0/VRMC_materials_mtoon.gd")
	var constraint = load("res://addons/vrm/1.0/VRMC_node_constraint.gd")
	var springbone = load("res://addons/vrm/1.0/VRMC_springBone.gd")
	var emissive = load("res://addons/vrm/1.0/VRMC_materials_hdr_emissiveMultiplier.gd")
	var vrm_animation = load("res://addons/vrm/1.0/VRMC_vrm_animation.gd")

	if vrm_ext: GLTFDocument.register_gltf_document_extension(vrm_ext.new(), true)
	if vrmc_vrm: GLTFDocument.register_gltf_document_extension(vrmc_vrm.new(), true)
	if mtoon: GLTFDocument.register_gltf_document_extension(mtoon.new(), true)
	if constraint: GLTFDocument.register_gltf_document_extension(constraint.new(), true)
	if springbone: GLTFDocument.register_gltf_document_extension(springbone.new(), true)
	if emissive: GLTFDocument.register_gltf_document_extension(emissive.new(), true)
	if vrm_animation: GLTFDocument.register_gltf_document_extension(vrm_animation.new(), true)

	print("[Godot] VRM extensions registered (Full Set + Animation)")

var directional_light: DirectionalLight3D = null
var world_env: WorldEnvironment = null

func setup_scene():
	cam_pivot = Node3D.new()
	add_child(cam_pivot)
	cam_pivot.position = Vector3(0, 1.1, 0) # Focus on upper body/face

	camera = Camera3D.new()
	cam_pivot.add_child(camera)
	camera.position = Vector3(0, 0, zoom_distance)

	directional_light = DirectionalLight3D.new()
	add_child(directional_light)
	directional_light.quaternion = Quaternion(Vector3.RIGHT, -PI/4)
	directional_light.light_energy = 0.6 # Reduced overall brightness
	directional_light.shadow_enabled = true

	world_env = WorldEnvironment.new()
	add_child(world_env)
	world_env.environment = Environment.new()
	world_env.environment.background_mode = Environment.BG_COLOR
	world_env.environment.background_color = Color(0.04, 0.04, 0.05)
	world_env.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	world_env.environment.ambient_light_color = Color.WHITE
	world_env.environment.ambient_light_energy = 0.3 # Reduced overall ambient energy

func _on_brightness_changed(brightness: float):
	print("[Godot] brightness_changed: ", brightness)
	if directional_light:
		directional_light.light_energy = brightness * 0.8
	if world_env and world_env.environment:
		world_env.environment.ambient_light_energy = brightness * 0.4

func _input(event):
	if is_camera_locked: return

	if event is InputEventScreenDrag:
		# Orbit rotation
		target_rotation.y -= event.relative.x * 0.005
		target_rotation.x -= event.relative.y * 0.005
		target_rotation.x = clamp(target_rotation.x, -0.5, 0.5)
		_save_camera()

	elif event is InputEventMagnifyGesture:
		# Zoom support
		zoom_distance = clamp(zoom_distance / event.factor, 0.5, 3.0)
		_save_camera()

func _save_camera():
	if Engine.has_singleton("GodotVrmPlugin"):
		var plugin = Engine.get_singleton("GodotVrmPlugin")
		plugin.onCameraMoved(target_rotation.x, target_rotation.y, zoom_distance)

func _resolve_path(path: String) -> String:
	if path.begins_with("vault://") or path.begins_with("res://") or path.begins_with("user://"):
		return path
	if path.begins_with("/"):
		var user_dir = ProjectSettings.globalize_path("user://")
		if path.begins_with(user_dir):
			return "user://" + path.substr(user_dir.length())
	return path

func _on_load_vrm_requested(path: String):
	print("[Godot] load_vrm_requested via Addon Loader: ", path)
	var resolved_path = _resolve_path(path)
	if not FileAccess.file_exists(resolved_path) and not FileAccess.file_exists(path):
		print("Error: Target VRM file path not found: ", path, " (resolved: ", resolved_path, ")")
		var plugin_err = Engine.get_singleton("GodotVrmPlugin")
		if plugin_err: plugin_err.onVrmLoaded()
		return
	var target_path = resolved_path if FileAccess.file_exists(resolved_path) else path

	# Explicitly load the script to avoid "Identifier not declared" parse errors
	# in standalone runtime environments where the class cache might be missing.
	var VRMLoaderScript = load("res://addons/vrm/vrm_loader.gd")
	if not VRMLoaderScript:
		print("Error: Could not load vrm_loader.gd script")
		return

	var vrm_loader = VRMLoaderScript.new()

	# Unload old avatar first to prevent node/skeleton conflicts
	if avatar:
		avatar.queue_free()
		avatar = null

	# Execute the addon's internal matrix-safe binding routine
	# This automatically processes skins, blendshapes, and springbones securely
	var avatar_node = vrm_loader.load_vrm_from_path(target_path)

	if avatar_node == null:
		print("Error: The VRM Loader returned an empty or corrupted asset for path: ", target_path)
		var plugin_err = Engine.get_singleton("GodotVrmPlugin")
		if plugin_err: plugin_err.onVrmLoaded()
		return

	avatar = avatar_node

	# Search for blink morph targets across all meshes
	blink_shapes.clear()
	_find_blink_shapes(avatar)
	print("[Godot] Found ", blink_shapes.size(), " blink morph targets")

	# Search for universal viseme / lip sync morph targets
	lip_sync_shapes["aa"].clear()
	lip_sync_shapes["ih"].clear()
	lip_sync_shapes["ou"].clear()
	lip_sync_shapes["ee"].clear()
	lip_sync_shapes["fallback"].clear()
	_find_viseme_shapes(avatar)
	print("[Godot] Viseme shapes found - aa: ", lip_sync_shapes["aa"].size(),
		  ", ih: ", lip_sync_shapes["ih"].size(),
		  ", ou: ", lip_sync_shapes["ou"].size(),
		  ", ee: ", lip_sync_shapes["ee"].size(),
		  ", fallback: ", lip_sync_shapes["fallback"].size())

	# Search for microexpression blendshapes across all meshes
	for k in expression_shapes.keys():
		expression_shapes[k].clear()
	active_expressions.clear()
	_find_expression_shapes(avatar)
	_setup_expression_fallbacks()
	var total_expr_shapes = 0
	for k in expression_shapes.keys():
		total_expr_shapes += expression_shapes[k].size()
	print("[Godot] Microexpression shapes found across categories: ", total_expr_shapes)

	# Setup dynamic tracking target
	skeleton_node = _find_skeleton(avatar)
	if skeleton_node:
		var skeleton = skeleton_node
		# Re-verify and force the retargeting profiles to stay clean
		skeleton.motion_scale = 1.0

		hips_bone_idx = skeleton.find_bone("Hips")
		if hips_bone_idx == -1:
			hips_bone_idx = skeleton.find_bone("hips")
		print("[Godot] Tracking bone index (Hips): ", hips_bone_idx)

		# Reset bone pose scales to absolute baseline (Fixes bulged thighs/knees)
		for i in range(skeleton.get_bone_count()):
			skeleton.set_bone_pose_scale(i, Vector3.ONE)

		# Clear out any hardcoded initialization offsets from raw storage
		skeleton.reset_bone_poses()

	# Mount the fully processed, un-distorted avatar node directly into your app view
	add_child(avatar)
	avatar.position = Vector3(0, 0, 0)
	var spec_ver = ""
	if avatar.has_meta("vrm_spec_version"):
		spec_ver = str(avatar.get_meta("vrm_spec_version"))
	if spec_ver.begins_with("1"):
		avatar.rotation_degrees = Vector3(0, 0, 0)
	else:
		avatar.rotation_degrees = Vector3(0, 180, 0) # Face camera for VRM 0.x

	print("[Godot] Avatar structure:")
	_print_tree(avatar, "  ")

	# Stop any animation player on the avatar to keep default T-pose
	var anim_player: AnimationPlayer = _find_animation_player(avatar)
	if anim_player:
		anim_player.stop()

	# Notify Kotlin
	var plugin = Engine.get_singleton("GodotVrmPlugin")
	if plugin: plugin.onVrmLoaded()

	if pending_anim_path != "":
		_on_load_anim_requested(pending_anim_path)
		pending_anim_path = ""

func _print_tree(node: Node, indent: String):
	print(indent, node.name, " (", node.get_class(), ")")
	for child in node.get_children():
		_print_tree(child, indent + "  ")

var is_speaking_active = false
var speech_time = 0.0
var current_audio_amplitude = 0.0

# Universal Viseme Buckets
var lip_sync_shapes = {
	"aa": [],
	"ih": [],
	"ou": [],
	"ee": [],
	"fallback": []
}

func _on_speaking_changed(is_speaking: bool):
	print("[Godot] speaking_changed: ", is_speaking)
	is_speaking_active = is_speaking

func _on_audio_amplitude_changed(amp: float):
	current_audio_amplitude = amp

func load_vrm(path: String):
	# Re-routing legacy call to the new signal-based logic
	_on_load_vrm_requested(path)

# Helper function to dig through the imported nodes and isolate the skeleton
func _find_skeleton(node: Node) -> Skeleton3D:
	if node is Skeleton3D:
		return node
	for child in node.get_children():
		var found = _find_skeleton(child)
		if found:
			return found
	return null

func _find_blink_shapes(node: Node):
	if node is MeshInstance3D:
		var mi: MeshInstance3D = node
		if mi.mesh:
			for i in range(mi.mesh.get_blend_shape_count()):
				var s_name = mi.mesh.get_blend_shape_name(i).to_lower()

				var is_blink = false
				# 1. Direct "blink" or "blinking"
				if s_name == "blink" or s_name == "blinking":
					is_blink = true
				# 2. Contains "eye" and "blink"
				elif s_name.contains("eye") and s_name.contains("blink"):
					is_blink = true
				# 3. Contains "eye", "close" and ("l"/"left" or "r"/"right")
				elif s_name.contains("eye") and s_name.contains("close"):
					if s_name.contains("left") or s_name.contains("right") or s_name.contains("_l") or s_name.contains("_r"):
						is_blink = true

				if is_blink:
					blink_shapes.append({ "mesh": mi, "idx": i })

	for child in node.get_children():
		_find_blink_shapes(child)

func _find_viseme_shapes(node: Node):
	if node is MeshInstance3D:
		var mi: MeshInstance3D = node
		if mi.mesh:
			for i in range(mi.mesh.get_blend_shape_count()):
				var s_name = mi.mesh.get_blend_shape_name(i).to_lower()

				# Match aa / open (Standard VRM, VRoid Fcl_MTH_A, VRChat vrc.v_aa, etc.)
				if s_name == "aa" or s_name == "vrc.v_aa" or s_name.ends_with("_aa") or s_name.contains("v_aa") or s_name == "fcl_mth_a" or s_name == "mouth_a" or s_name == "a":
					lip_sync_shapes["aa"].append({ "mesh": mi, "idx": i })
				# Match ih / i
				elif s_name == "ih" or s_name == "vrc.v_ih" or s_name.ends_with("_ih") or s_name.contains("v_ih") or s_name == "fcl_mth_i" or s_name == "i":
					lip_sync_shapes["ih"].append({ "mesh": mi, "idx": i })
				# Match ou / oh / u / o
				elif s_name == "ou" or s_name == "oh" or s_name == "vrc.v_ou" or s_name == "vrc.v_oh" or s_name.ends_with("_ou") or s_name.ends_with("_oh") or s_name.contains("v_ou") or s_name.contains("v_oh") or s_name == "fcl_mth_u" or s_name == "fcl_mth_o" or s_name == "u" or s_name == "o":
					lip_sync_shapes["ou"].append({ "mesh": mi, "idx": i })
				# Match ee / e
				elif s_name == "ee" or s_name == "e" or s_name == "vrc.v_e" or s_name.ends_with("_e") or s_name.contains("v_e") or s_name == "fcl_mth_e":
					lip_sync_shapes["ee"].append({ "mesh": mi, "idx": i })
				# Fallback: jawOpen / mouthOpen
				elif s_name == "jawopen" or s_name == "mouthopen" or s_name == "jaw_open":
					lip_sync_shapes["fallback"].append({ "mesh": mi, "idx": i })

	for child in node.get_children():
		_find_viseme_shapes(child)

func _find_expression_shapes(node: Node):
	if node is MeshInstance3D:
		var mi: MeshInstance3D = node
		if mi.mesh:
			for i in range(mi.mesh.get_blend_shape_count()):
				var s_name = mi.mesh.get_blend_shape_name(i).to_lower()
				_map_expression_shape(mi, i, s_name)

	for child in node.get_children():
		_find_expression_shapes(child)

func _map_expression_shape(mi: MeshInstance3D, idx: int, s_name: String):
	var is_mth = s_name.contains("mth") or s_name.contains("mouth") or s_name.contains("lip") or s_name.contains("jaw") or s_name.contains("smile") or s_name.contains("pout")

	# Happy / Joy
	if s_name == "happy" or s_name == "joy" or s_name == "fcl_mth_smile" or s_name == "fcl_eye_joy" or s_name.contains("mouth_smile") or s_name.contains("eye_joy") or s_name.ends_with("_joy") or s_name.ends_with("_happy"):
		expression_shapes["happy"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Angry
	if s_name == "angry" or s_name == "anger" or s_name == "fcl_brw_angry" or s_name == "fcl_eye_angry" or s_name.contains("brow_down") or s_name.contains("browdown") or s_name.ends_with("_angry"):
		expression_shapes["angry"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Annoyed
	if s_name == "annoyed" or s_name == "fcl_brw_angry" or s_name.contains("brow_down"):
		expression_shapes["annoyed"].append({ "mesh": mi, "idx": idx, "weight_mult": 0.85, "is_mouth": is_mth })

	# Sad / Sorrow
	if s_name == "sad" or s_name == "sorrow" or s_name == "fcl_brw_sorrow" or s_name == "fcl_eye_sorrow" or s_name.contains("brow_up") or s_name.ends_with("_sorrow") or s_name.ends_with("_sad"):
		expression_shapes["sad"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Surprised
	if s_name == "surprised" or s_name == "surprise" or s_name == "fcl_eye_surprised" or s_name == "fcl_brw_surprised" or s_name.contains("eye_wide") or s_name.ends_with("_surprised"):
		expression_shapes["surprised"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Smug / Smirk
	if s_name == "smug" or s_name == "smirk" or s_name == "fcl_mth_smug" or s_name.contains("mouth_smug") or s_name.contains("smile_r") or s_name.contains("smile_l"):
		expression_shapes["smug"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Thinking / Skeptical
	if s_name == "thinking" or s_name == "fcl_brw_doubt" or s_name.contains("doubt") or s_name.contains("skeptical"):
		expression_shapes["thinking"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Wink
	if s_name == "wink" or s_name == "wink_l" or s_name == "wink_r" or s_name == "fcl_eye_wink" or s_name == "blink_l" or s_name == "blink_r":
		expression_shapes["wink"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Blush
	if s_name == "blush" or s_name == "fcl_ha_blush" or s_name.contains("blush"):
		expression_shapes["blush"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Pout
	if s_name == "pout" or s_name == "fcl_mth_pout" or s_name.contains("pout") or s_name.contains("pucker"):
		expression_shapes["pout"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

	# Relaxed
	if s_name == "relaxed" or s_name == "fun" or s_name == "fcl_mth_fun" or s_name.ends_with("_relaxed"):
		expression_shapes["relaxed"].append({ "mesh": mi, "idx": idx, "weight_mult": 1.0, "is_mouth": is_mth })

func _setup_expression_fallbacks():
	# Smart fallbacks for basic VRMs that only have 5 basic shapes
	if expression_shapes["smug"].is_empty() and not expression_shapes["happy"].is_empty():
		for item in expression_shapes["happy"]:
			expression_shapes["smug"].append({ "mesh": item.mesh, "idx": item.idx, "weight_mult": 0.5, "is_mouth": item.is_mouth })
	if expression_shapes["annoyed"].is_empty() and not expression_shapes["angry"].is_empty():
		for item in expression_shapes["angry"]:
			expression_shapes["annoyed"].append({ "mesh": item.mesh, "idx": item.idx, "weight_mult": 0.7, "is_mouth": item.is_mouth })
	if expression_shapes["thinking"].is_empty() and not expression_shapes["sad"].is_empty():
		for item in expression_shapes["sad"]:
			expression_shapes["thinking"].append({ "mesh": item.mesh, "idx": item.idx, "weight_mult": 0.5, "is_mouth": item.is_mouth })
	if expression_shapes["wink"].is_empty() and not blink_shapes.is_empty():
		for item in blink_shapes:
			expression_shapes["wink"].append({ "mesh": item.mesh, "idx": item.idx, "weight_mult": 0.8, "is_mouth": false })
	if expression_shapes["relaxed"].is_empty() and not expression_shapes["happy"].is_empty():
		for item in expression_shapes["happy"]:
			expression_shapes["relaxed"].append({ "mesh": item.mesh, "idx": item.idx, "weight_mult": 0.4, "is_mouth": item.is_mouth })

func _process(delta):
	if avatar:
		var vrma_skel = avatar.find_child("VRMAVirtualSkeleton", true, false) as Skeleton3D
		if vrma_skel and vrma_skel.has_meta("bone_node_pairs") and vrma_skel.has_meta("target_skel"):
			var target_skel: Skeleton3D = vrma_skel.get_meta("target_skel")
			if is_instance_valid(target_skel):
				for pair in vrma_skel.get_meta("bone_node_pairs"):
					var n: Node3D = pair["node"]
					if is_instance_valid(n):
						var src_idx: int = pair["bone_idx"]
						vrma_skel.set_bone_pose_position(src_idx, n.position)
						vrma_skel.set_bone_pose_rotation(src_idx, n.quaternion)

						var b_name: String = vrma_skel.get_bone_name(src_idx)
						var dst_idx: int = target_skel.find_bone(b_name)
						if dst_idx != -1:
							# Transfer rotation cleanly via global rest space
							var src_g_rest: Basis = vrma_skel.get_bone_global_rest(src_idx).basis
							var dst_g_rest: Basis = target_skel.get_bone_global_rest(dst_idx).basis
							var src_delta: Basis = vrma_skel.get_bone_rest(src_idx).basis.inverse() * Basis(n.quaternion)
							var dst_delta: Basis = dst_g_rest.inverse() * (src_g_rest * src_delta * src_g_rest.inverse()) * dst_g_rest
							target_skel.set_bone_pose_rotation(dst_idx, (target_skel.get_bone_rest(dst_idx).basis * dst_delta).get_rotation_quaternion())

							# Transfer Hips position scaled to target skeleton height
							if b_name == "Hips":
								var src_hip_y: float = max(0.001, vrma_skel.get_bone_global_rest(src_idx).origin.y)
								var dst_hip_y: float = target_skel.get_bone_global_rest(dst_idx).origin.y
								var pos_delta: Vector3 = (n.position - vrma_skel.get_bone_rest(src_idx).origin) * (dst_hip_y / src_hip_y)
								target_skel.set_bone_pose_position(dst_idx, target_skel.get_bone_rest(dst_idx).origin + pos_delta)

	# Smooth camera movement
	current_rotation = current_rotation.lerp(target_rotation, delta * 10.0)
	cam_pivot.rotation.x = current_rotation.x
	cam_pivot.rotation.y = current_rotation.y
	camera.position.z = lerp(camera.position.z, zoom_distance, delta * 10.0)

	# Dynamic Character Focusing
	if skeleton_node and hips_bone_idx != -1:
		var hips_pose = skeleton_node.get_bone_global_pose(hips_bone_idx)
		var target_pos = skeleton_node.to_global(hips_pose.origin)
		# Add a vertical offset to focus on chest/face area instead of exactly the hips
		target_pos.y += 0.4
		cam_pivot.global_position = cam_pivot.global_position.lerp(target_pos, delta * 5.0)

	# --- Blinking Logic ---
	blink_timer += delta
	if not is_blinking:
		if blink_timer >= next_blink_time:
			is_blinking = true
			blink_timer = 0.0
	else:
		# Simple triangle wave for blink: 0 -> 1 -> 0
		var half_dur = blink_duration / 2.0
		if blink_timer < half_dur:
			blink_value = blink_timer / half_dur
		elif blink_timer < blink_duration:
			blink_value = 1.0 - ((blink_timer - half_dur) / half_dur)
		else:
			blink_value = 0.0
			is_blinking = false
			blink_timer = 0.0
			next_blink_time = randf_range(2.0, 6.0) # Randomize next blink

		for item in blink_shapes:
			item.mesh.set_blend_shape_value(item.idx, blink_value)

	# --- Lip Sync / Speaking ---
	if avatar:
		if is_speaking_active:
			speech_time += delta * 12.0

			var amp_factor = current_audio_amplitude if current_audio_amplitude > 0.01 else 0.6

			var w_aa = (max(0.0, sin(speech_time * 1.3) * cos(speech_time * 0.7)) * 0.7 + 0.1) * amp_factor
			var w_ih = (max(0.0, sin(speech_time * 2.1 + 1.0)) * 0.5) * amp_factor
			var w_ou = (max(0.0, cos(speech_time * 1.7 - 0.5)) * 0.5) * amp_factor
			var w_ee = (max(0.0, sin(speech_time * 2.8)) * 0.4) * amp_factor

			for item in lip_sync_shapes["aa"]:
				var current = item.mesh.get_blend_shape_value(item.idx)
				item.mesh.set_blend_shape_value(item.idx, lerp(current, w_aa, delta * 15.0))
			for item in lip_sync_shapes["ih"]:
				var current = item.mesh.get_blend_shape_value(item.idx)
				item.mesh.set_blend_shape_value(item.idx, lerp(current, w_ih, delta * 15.0))
			for item in lip_sync_shapes["ou"]:
				var current = item.mesh.get_blend_shape_value(item.idx)
				item.mesh.set_blend_shape_value(item.idx, lerp(current, w_ou, delta * 15.0))
			for item in lip_sync_shapes["ee"]:
				var current = item.mesh.get_blend_shape_value(item.idx)
				item.mesh.set_blend_shape_value(item.idx, lerp(current, w_ee, delta * 15.0))

			if lip_sync_shapes["aa"].is_empty() and lip_sync_shapes["ih"].is_empty() and lip_sync_shapes["ou"].is_empty():
				for item in lip_sync_shapes["fallback"]:
					var current = item.mesh.get_blend_shape_value(item.idx)
					item.mesh.set_blend_shape_value(item.idx, lerp(current, w_aa, delta * 15.0))
		else:
			speech_time = 0.0
			current_audio_amplitude = 0.0
			for key in lip_sync_shapes.keys():
				for item in lip_sync_shapes[key]:
					var current = item.mesh.get_blend_shape_value(item.idx)
					if current > 0.001:
						item.mesh.set_blend_shape_value(item.idx, lerp(current, 0.0, delta * 15.0))
					else:
						item.mesh.set_blend_shape_value(item.idx, 0.0)

	# --- Microexpression Evaluation & Blending ---
	var target_expression_values = {} # item -> float (weight)
	var finished_expressions = []

	for expr_key in active_expressions.keys():
		var data = active_expressions[expr_key]
		data["elapsed"] += delta
		var elapsed = data["elapsed"]
		var dur = data["duration"]
		var atk = data["attack"]
		var dec = data["decay"]
		var target_w = data["target_weight"]
		var current_w = 0.0

		if elapsed < atk and atk > 0.0:
			current_w = lerp(0.0, target_w, elapsed / atk)
		elif elapsed < (dur - dec):
			current_w = target_w
		elif elapsed < dur and dec > 0.0:
			var dec_progress = (elapsed - (dur - dec)) / dec
			current_w = lerp(target_w, 0.0, dec_progress)
		else:
			current_w = 0.0
			finished_expressions.append(expr_key)

		data["current_weight"] = current_w

		if expression_shapes.has(expr_key):
			for item in expression_shapes[expr_key]:
				var mult = item.weight_mult
				var w = current_w * mult
				# Prevent mouth distortion during active lip-sync
				if item.is_mouth and is_speaking_active:
					w = min(w, 0.25)
				if not target_expression_values.has(item) or target_expression_values[item] < w:
					target_expression_values[item] = w

	for f in finished_expressions:
		active_expressions.erase(f)

	# Autonomous Thinking microexpression when LLM is generating
	if is_generating_active and not active_expressions.has("thinking"):
		thinking_blend_weight = lerp(thinking_blend_weight, 0.45, delta * 4.0)
		if expression_shapes.has("thinking"):
			for item in expression_shapes["thinking"]:
				var w = thinking_blend_weight * item.weight_mult
				if not target_expression_values.has(item) or target_expression_values[item] < w:
					target_expression_values[item] = w
	elif thinking_blend_weight > 0.001:
		thinking_blend_weight = lerp(thinking_blend_weight, 0.0, delta * 6.0)
		if expression_shapes.has("thinking"):
			for item in expression_shapes["thinking"]:
				var w = thinking_blend_weight * item.weight_mult
				if not target_expression_values.has(item) or target_expression_values[item] < w:
					target_expression_values[item] = w

	# Apply smooth blendshape weights for active expressions
	for item in target_expression_values.keys():
		var cur = item.mesh.get_blend_shape_value(item.idx)
		var desired = target_expression_values[item]
		item.mesh.set_blend_shape_value(item.idx, lerp(cur, desired, delta * 12.0))

	# Smoothly decay any idle expression blendshapes that are not currently active
	for expr_key in expression_shapes.keys():
		for item in expression_shapes[expr_key]:
			if not target_expression_values.has(item):
				var cur = item.mesh.get_blend_shape_value(item.idx)
				if cur > 0.005:
					item.mesh.set_blend_shape_value(item.idx, lerp(cur, 0.0, delta * 8.0))
