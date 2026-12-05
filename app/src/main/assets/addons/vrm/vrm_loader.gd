extends RefCounted
class_name VRMLoader

var last_rests: Dictionary = {}   # source bone/node name -> rest Transform3D

const BONE_ALIASES := {
	"Spine1": "Chest", "Spine2": "UpperChest",
	"LeftArm": "LeftUpperArm", "LeftForeArm": "LeftLowerArm",
	"RightArm": "RightUpperArm", "RightForeArm": "RightLowerArm",
	"LeftUpLeg": "LeftUpperLeg", "LeftLeg": "LeftLowerLeg",
	"RightUpLeg": "RightUpperLeg", "RightLeg": "RightLowerLeg",
	"LeftToeBase": "LeftToes", "RightToeBase": "RightToes",
	"LeftHandThumb1": "LeftThumbMetacarpal", "LeftHandThumb2": "LeftThumbProximal", "LeftHandThumb3": "LeftThumbDistal",
	"LeftHandIndex1": "LeftIndexProximal", "LeftHandIndex2": "LeftIndexIntermediate", "LeftHandIndex3": "LeftIndexDistal",
	"LeftHandMiddle1": "LeftMiddleProximal", "LeftHandMiddle2": "LeftMiddleIntermediate", "LeftHandMiddle3": "LeftMiddleDistal",
	"LeftHandRing1": "LeftRingProximal", "LeftHandRing2": "LeftRingIntermediate", "LeftHandRing3": "LeftRingDistal",
	"LeftHandPinky1": "LeftLittleProximal", "LeftHandPinky2": "LeftLittleIntermediate", "LeftHandPinky3": "LeftLittleDistal",
	"RightHandThumb1": "RightThumbMetacarpal", "RightHandThumb2": "RightThumbProximal", "RightHandThumb3": "RightThumbDistal",
	"RightHandIndex1": "RightIndexProximal", "RightHandIndex2": "RightIndexIntermediate", "RightHandIndex3": "RightIndexDistal",
	"RightHandMiddle1": "RightMiddleProximal", "RightHandMiddle2": "RightMiddleIntermediate", "RightHandMiddle3": "RightMiddleDistal",
	"RightHandRing1": "RightRingProximal", "RightHandRing2": "RightRingIntermediate", "RightHandRing3": "RightRingDistal",
	"RightHandPinky1": "RightLittleProximal", "RightHandPinky2": "RightLittleIntermediate", "RightHandPinky3": "RightLittleDistal",
	# VRoid names, in case you bake in Blender keeping original names:
	"J_Bip_C_Hips": "Hips", "J_Bip_C_Spine": "Spine", "J_Bip_C_Chest": "Chest",
	"J_Bip_C_UpperChest": "UpperChest", "J_Bip_C_Neck": "Neck", "J_Bip_C_Head": "Head",
	"J_Bip_L_Shoulder": "LeftShoulder", "J_Bip_L_UpperArm": "LeftUpperArm",
	"J_Bip_L_LowerArm": "LeftLowerArm", "J_Bip_L_Hand": "LeftHand",
	"J_Bip_R_Shoulder": "RightShoulder", "J_Bip_R_UpperArm": "RightUpperArm",
	"J_Bip_R_LowerArm": "RightLowerArm", "J_Bip_R_Hand": "RightHand",
	"J_Bip_L_UpperLeg": "LeftUpperLeg", "J_Bip_L_LowerLeg": "LeftLowerLeg",
	"J_Bip_L_Foot": "LeftFoot", "J_Bip_L_ToeBase": "LeftToes",
	"J_Bip_R_UpperLeg": "RightUpperLeg", "J_Bip_R_LowerLeg": "RightLowerLeg",
	"J_Bip_R_Foot": "RightFoot", "J_Bip_R_ToeBase": "RightToes",
}

# Unity HumanTrait muscle table.
# Each entry: [bone, godot_axis_x, godot_axis_y, godot_axis_z, min_deg, max_deg, invert]
# Axes are in Godot right-hand space (Unity left-hand X/Z flipped: X->-X, Z->-Z).
# "invert" flips the sign for mirrored right-side muscles.
const MUSCLE_DEF := [
	# idx  bone                  gx   gy   gz    min    max   inv
	[  0, "Spine",               1.0, 0.0, 0.0, -40.0,  40.0, false],  # Spine Front-Back
	[  1, "Spine",               0.0, 0.0,-1.0, -40.0,  40.0, false],  # Spine Left-Right
	[  2, "Spine",               0.0,-1.0, 0.0, -40.0,  40.0, false],  # Spine Twist L-R
	[  3, "Chest",               1.0, 0.0, 0.0, -40.0,  40.0, false],  # Chest Front-Back
	[  4, "Chest",               0.0, 0.0,-1.0, -40.0,  40.0, false],  # Chest Left-Right
	[  5, "Chest",               0.0,-1.0, 0.0, -40.0,  40.0, false],  # Chest Twist L-R
	[  6, "UpperChest",          1.0, 0.0, 0.0, -20.0,  20.0, false],  # UpperChest Front-Back
	[  7, "UpperChest",          0.0, 0.0,-1.0, -20.0,  20.0, false],  # UpperChest Left-Right
	[  8, "UpperChest",          0.0,-1.0, 0.0, -20.0,  20.0, false],  # UpperChest Twist L-R
	[  9, "Neck",                1.0, 0.0, 0.0, -40.0,  40.0, false],  # Neck Nod Down-Up
	[ 10, "Neck",                0.0, 0.0,-1.0, -40.0,  40.0, false],  # Neck Tilt L-R
	[ 11, "Neck",                0.0,-1.0, 0.0, -40.0,  40.0, false],  # Neck Turn L-R
	[ 12, "Head",                1.0, 0.0, 0.0, -40.0,  40.0, false],  # Head Nod Down-Up
	[ 13, "Head",                0.0, 0.0,-1.0, -40.0,  40.0, false],  # Head Tilt L-R
	[ 14, "Head",                0.0,-1.0, 0.0, -40.0,  40.0, false],  # Head Turn L-R
	# 15-20: Eyes/Jaw - skip (handled by blendshapes)
	[ 21, "LeftUpperLeg",       -1.0, 0.0, 0.0, -90.0,  50.0, false],  # Left Upper Leg Front-Back
	[ 22, "LeftUpperLeg",        0.0, 0.0, 1.0, -60.0,  60.0, false],  # Left Upper Leg In-Out
	[ 23, "LeftUpperLeg",        0.0, 1.0, 0.0, -60.0,  60.0, false],  # Left Upper Leg Twist I-O
	[ 24, "LeftLowerLeg",        1.0, 0.0, 0.0,-160.0,   0.0, false],  # Left Lower Leg Stretch
	[ 25, "LeftLowerLeg",        0.0, 1.0, 0.0, -90.0,  90.0, false],  # Left Lower Leg Twist I-O
	[ 26, "LeftFoot",           -1.0, 0.0, 0.0, -50.0,  50.0, false],  # Left Foot Up-Down
	[ 27, "LeftFoot",            0.0, 0.0,-1.0, -30.0,  30.0, false],  # Left Foot Twist I-O
	[ 28, "LeftToes",           -1.0, 0.0, 0.0, -50.0,  50.0, false],  # Left Toes Up-Down
	[ 29, "RightUpperLeg",      -1.0, 0.0, 0.0, -90.0,  50.0, false],  # Right Upper Leg Front-Back
	[ 30, "RightUpperLeg",       0.0, 0.0,-1.0, -60.0,  60.0, true ],  # Right Upper Leg In-Out
	[ 31, "RightUpperLeg",       0.0,-1.0, 0.0, -60.0,  60.0, true ],  # Right Upper Leg Twist I-O
	[ 32, "RightLowerLeg",       1.0, 0.0, 0.0,-160.0,   0.0, false],  # Right Lower Leg Stretch
	[ 33, "RightLowerLeg",       0.0,-1.0, 0.0, -90.0,  90.0, true ],  # Right Lower Leg Twist I-O
	[ 34, "RightFoot",          -1.0, 0.0, 0.0, -50.0,  50.0, false],  # Right Foot Up-Down
	[ 35, "RightFoot",           0.0, 0.0, 1.0, -30.0,  30.0, true ],  # Right Foot Twist I-O
	[ 36, "RightToes",          -1.0, 0.0, 0.0, -50.0,  50.0, false],  # Right Toes Up-Down
	[ 37, "LeftShoulder",        0.0, 0.0, 1.0, -15.0,  30.0, false],  # Left Shoulder Down-Up
	[ 38, "LeftShoulder",        1.0, 0.0, 0.0, -15.0,  15.0, false],  # Left Shoulder Front-Back
	[ 39, "LeftUpperArm",        0.0, 0.0, 1.0, -60.0, 100.0, false],  # Left Arm Down-Up
	[ 40, "LeftUpperArm",        0.0, 0.0, 0.0,   0.0,   0.0, false],  # Left Arm Front-Back (unused idx placeholder)
	[ 41, "LeftUpperArm",        0.0, 1.0, 0.0,-100.0, 100.0, false],  # Left Arm Twist I-O
	[ 42, "LeftLowerArm",        0.0, 1.0, 0.0,-160.0,   0.0, false],  # Left Forearm Stretch
	[ 43, "LeftLowerArm",        1.0, 0.0, 0.0, -90.0,  90.0, false],  # Left Forearm Twist I-O
	[ 44, "LeftHand",            0.0, 0.0, 1.0, -80.0,  80.0, false],  # Left Hand Down-Up
	[ 45, "LeftHand",            0.0,-1.0, 0.0, -40.0,  40.0, false],  # Left Hand In-Out
	[ 46, "RightShoulder",       0.0, 0.0,-1.0, -15.0,  30.0, true ],  # Right Shoulder Down-Up
	[ 47, "RightShoulder",       1.0, 0.0, 0.0, -15.0,  15.0, true ],  # Right Shoulder Front-Back
	[ 48, "RightUpperArm",       0.0, 0.0,-1.0, -60.0, 100.0, true ],  # Right Arm Down-Up
	[ 49, "RightUpperArm",       0.0, 0.0, 0.0,   0.0,   0.0, false],  # Right Arm Front-Back (unused)
	[ 50, "RightUpperArm",       0.0,-1.0, 0.0,-100.0, 100.0, true ],  # Right Arm Twist I-O
	[ 51, "RightLowerArm",       0.0,-1.0, 0.0,-160.0,   0.0, true ],  # Right Forearm Stretch
	[ 52, "RightLowerArm",       1.0, 0.0, 0.0, -90.0,  90.0, true ],  # Right Forearm Twist I-O
	[ 53, "RightHand",           0.0, 0.0,-1.0, -80.0,  80.0, true ],  # Right Hand Down-Up
	[ 54, "RightHand",           0.0, 1.0, 0.0, -40.0,  40.0, true ],  # Right Hand In-Out
	# Left fingers (55-74)
	[ 55, "LeftThumbMetacarpal", 0.0, 0.0, 1.0, -20.0,  20.0, false],
	[ 56, "LeftThumbMetacarpal", 0.0,-1.0, 0.0, -25.0,  25.0, false],
	[ 57, "LeftThumbProximal",   0.0, 0.0, 1.0, -40.0,  35.0, false],
	[ 58, "LeftThumbDistal",     0.0, 0.0, 1.0, -40.0,  35.0, false],
	[ 59, "LeftIndexProximal",   0.0, 0.0, 1.0, -50.0,  50.0, false],
	[ 60, "LeftIndexProximal",   0.0,-1.0, 0.0, -20.0,  20.0, false],
	[ 61, "LeftIndexIntermediate",0.0, 0.0, 1.0, -45.0,  45.0, false],
	[ 62, "LeftIndexDistal",     0.0, 0.0, 1.0, -45.0,  45.0, false],
	[ 63, "LeftMiddleProximal",  0.0, 0.0, 1.0, -50.0,  50.0, false],
	[ 64, "LeftMiddleProximal",  0.0,-1.0, 0.0,  -7.5,   7.5, false],
	[ 65, "LeftMiddleIntermediate",0.0,0.0, 1.0, -45.0,  45.0, false],
	[ 66, "LeftMiddleDistal",    0.0, 0.0, 1.0, -45.0,  45.0, false],
	[ 67, "LeftRingProximal",    0.0, 0.0, 1.0, -50.0,  50.0, false],
	[ 68, "LeftRingProximal",    0.0,-1.0, 0.0,  -7.5,   7.5, false],
	[ 69, "LeftRingIntermediate",0.0, 0.0, 1.0, -45.0,  45.0, false],
	[ 70, "LeftRingDistal",      0.0, 0.0, 1.0, -45.0,  45.0, false],
	[ 71, "LeftLittleProximal",  0.0, 0.0, 1.0, -50.0,  50.0, false],
	[ 72, "LeftLittleProximal",  0.0,-1.0, 0.0, -20.0,  20.0, false],
	[ 73, "LeftLittleIntermediate",0.0,0.0, 1.0, -45.0,  45.0, false],
	[ 74, "LeftLittleDistal",    0.0, 0.0, 1.0, -45.0,  45.0, false],
	# Right fingers (75-94)
	[ 75, "RightThumbMetacarpal",0.0, 0.0,-1.0, -20.0,  20.0, true ],
	[ 76, "RightThumbMetacarpal",0.0, 1.0, 0.0, -25.0,  25.0, true ],
	[ 77, "RightThumbProximal",  0.0, 0.0,-1.0, -40.0,  35.0, true ],
	[ 78, "RightThumbDistal",    0.0, 0.0,-1.0, -40.0,  35.0, true ],
	[ 79, "RightIndexProximal",  0.0, 0.0,-1.0, -50.0,  50.0, true ],
	[ 80, "RightIndexProximal",  0.0, 1.0, 0.0, -20.0,  20.0, true ],
	[ 81, "RightIndexIntermediate",0.0,0.0,-1.0, -45.0,  45.0, true ],
	[ 82, "RightIndexDistal",    0.0, 0.0,-1.0, -45.0,  45.0, true ],
	[ 83, "RightMiddleProximal", 0.0, 0.0,-1.0, -50.0,  50.0, true ],
	[ 84, "RightMiddleProximal", 0.0, 1.0, 0.0,  -7.5,   7.5, true ],
	[ 85, "RightMiddleIntermediate",0.0,0.0,-1.0,-45.0,  45.0, true ],
	[ 86, "RightMiddleDistal",   0.0, 0.0,-1.0, -45.0,  45.0, true ],
	[ 87, "RightRingProximal",   0.0, 0.0,-1.0, -50.0,  50.0, true ],
	[ 88, "RightRingProximal",   0.0, 1.0, 0.0,  -7.5,   7.5, true ],
	[ 89, "RightRingIntermediate",0.0,0.0,-1.0, -45.0,  45.0, true ],
	[ 90, "RightRingDistal",     0.0, 0.0,-1.0, -45.0,  45.0, true ],
	[ 91, "RightLittleProximal", 0.0, 0.0,-1.0, -50.0,  50.0, true ],
	[ 92, "RightLittleProximal", 0.0, 1.0, 0.0, -20.0,  20.0, true ],
	[ 93, "RightLittleIntermediate",0.0,0.0,-1.0,-45.0,  45.0, true ],
	[ 94, "RightLittleDistal",   0.0, 0.0,-1.0, -45.0,  45.0, true ],
]

# Converts a Unity muscle value [-1..1] to degrees using HumanTrait min/max.
func _muscle_to_deg(m: float, min_deg: float, max_deg: float) -> float:
	return m * max_deg if m >= 0.0 else m * abs(min_deg)

# Applies a Unity HumanPose muscles array directly to a Godot Skeleton3D.
# This bypasses AnimationPlayer entirely to avoid rest-pose compounding.
func apply_unity_pose_to_skeleton(muscles: Array, body_pos: Vector3, body_rot: Quaternion, skeleton: Skeleton3D) -> void:
	# Reset to rest pose first
	skeleton.reset_bone_poses()

	# Hips position: Unity Y-up left-hand -> Godot Y-up right-hand (flip Z)
	var hips_idx: int = skeleton.find_bone("Hips")
	if hips_idx != -1:
		var rest_pos: Vector3 = skeleton.get_bone_rest(hips_idx).origin
		# Scale the normalized bodyPosition by the skeleton's actual hips height
		var hips_rest_h: float = abs(skeleton.get_bone_global_rest(hips_idx).origin.y)
		var scale_factor: float = hips_rest_h if hips_rest_h > 0.01 else 1.0
		var godot_pos: Vector3 = Vector3(body_pos.x, body_pos.y, -body_pos.z) * scale_factor
		skeleton.set_bone_pose_position(hips_idx, godot_pos)
		# Hips rotation: flip X and Y signs for left->right hand conversion
		var godot_rot: Quaternion = Quaternion(-body_rot.x, -body_rot.y, body_rot.z, body_rot.w).normalized()
		skeleton.set_bone_pose_rotation(hips_idx, godot_rot)

	# Accumulate per-bone quaternion deltas from muscles
	var bone_quats: Dictionary = {}
	for def in MUSCLE_DEF:
		var m_idx: int = def[0]
		if m_idx >= muscles.size(): continue
		var m_val: float = float(muscles[m_idx])
		if abs(m_val) < 0.00001: continue
		var b_name: String = def[1]
		var axis := Vector3(def[2], def[3], def[4])
		if axis.length_squared() < 0.0001: continue  # placeholder entry
		var min_deg: float = def[5]
		var max_deg: float = def[6]
		var invert: bool = def[7]
		var deg := _muscle_to_deg(m_val, min_deg, max_deg)
		if invert: deg = -deg
		var rad := deg_to_rad(deg)
		var step_q := Quaternion(axis.normalized(), rad)
		if not bone_quats.has(b_name):
			bone_quats[b_name] = Quaternion.IDENTITY
		bone_quats[b_name] = (bone_quats[b_name] * step_q).normalized()

	# Apply to skeleton bones (try canonical name + aliases)
	for b_name in bone_quats.keys():
		var bidx := skeleton.find_bone(b_name)
		if bidx == -1:
			# Try alias lookup
			for alias_src in BONE_ALIASES.keys():
				if BONE_ALIASES[alias_src] == b_name:
					bidx = skeleton.find_bone(alias_src)
					if bidx != -1: break
		if bidx == -1: continue
		skeleton.set_bone_pose_rotation(bidx, bone_quats[b_name])

func load_vrm_from_path(path: String) -> Node:
	var doc = GLTFDocument.new()
	var state = GLTFState.new()

	# Pass essential VRM metadata to the state BEFORE loading
	state.set_additional_data("vrm/head_hiding_method", 0)
	state.handle_binary_image = GLTFState.HANDLE_BINARY_EMBED_AS_UNCOMPRESSED

	# Use standard binds (0) for runtime stability
	var error = doc.append_from_file(path, state, 0)
	if error != OK:
		printerr("VRMLoader: Failed to parse VRM: ", error)
		return null

	var generated_node = doc.generate_scene(state)

	# ISSUE 3 FIX: Node Duplication Workaround
	# Godot 4 has a bug where runtime-loaded GLTF scenes can deform on the first frame.
	# Duplicating the node tree forces the skeleton and bone-skin mapping to initialize correctly
	# without the strict type-mismatch errors caused by PackedScene.
	var final_node = generated_node.duplicate(Node.DUPLICATE_SIGNALS | Node.DUPLICATE_GROUPS | Node.DUPLICATE_SCRIPTS)
	generated_node.free()

	return final_node

func load_vrma_scene_from_vault_bytes(bytes: PackedByteArray) -> Array:
	if bytes.is_empty():
		return []
	var doc := GLTFDocument.new()
	var state := GLTFState.new()
	state.handle_binary_image = GLTFState.HANDLE_BINARY_EMBED_AS_UNCOMPRESSED
	if doc.append_from_buffer(bytes, "", state, 0) == OK:
		var scene = doc.generate_scene(state)
		return [scene, state]
	return []

func load_vrma_from_path(path: String) -> AnimationLibrary:
	last_rests = {}
	var doc := GLTFDocument.new()
	var state := GLTFState.new()
	state.handle_binary_image = GLTFState.HANDLE_BINARY_EMBED_AS_UNCOMPRESSED
	if doc.append_from_file(path, state, 0) != OK:
		push_error("VRMLoader: cannot parse " + path); return null
	var root := doc.generate_scene(state)
	var player := _find_animation_player(root)
	if player == null:
		root.free(); return null
	var lib := AnimationLibrary.new()
	for lib_name in player.get_animation_library_list():
		var l := player.get_animation_library(lib_name)
		for an in l.get_animation_list():
			lib.add_animation(an, l.get_animation(an))
	# capture SOURCE rest poses before freeing the scene (needed for retargeting)
	var skel := _find_skeleton(root)
	if skel:
		for i in skel.get_bone_count():
			last_rests[String(skel.get_bone_name(i))] = skel.get_bone_global_rest(i)
	else:
		_collect_global_rests(root, last_rests)
	root.free()
	return lib

func load_json_anim_from_path(path: String) -> AnimationLibrary:
	last_rests = {}
	if not FileAccess.file_exists(path):
		push_error("VRMLoader: JSON pose file not found: " + path)
		return null
	var f := FileAccess.open(path, FileAccess.READ)
	if f == null:
		push_error("VRMLoader: Failed to open JSON pose file: " + path)
		return null
	var txt := f.get_as_text()
	f.close()
	var json := JSON.new()
	if json.parse(txt) != OK:
		push_error("VRMLoader: Failed to parse JSON pose: " + json.get_error_message())
		return null
	var data: Dictionary = json.data
	var stem := path.get_file().get_basename()
	return load_json_anim_from_dict(data, stem)

func load_json_anim_from_dict(data: Dictionary, anim_name: String = "pose") -> AnimationLibrary:
	last_rests = {}
	var lib := AnimationLibrary.new()
	var anim := Animation.new()
	anim.length = float(data.get("length", 1.0))
	anim.loop_mode = Animation.LOOP_LINEAR if bool(data.get("loop", true)) else Animation.LOOP_NONE

	if data.has("boneRotationDeltas") or data.has("hipsRotation") or data.has("hipsNormalizedPosition"):
		var hips_pos_dict: Dictionary = data.get("hipsNormalizedPosition", {})
		var hips_rot_dict: Dictionary = data.get("hipsRotation", {})
		var bone_deltas_dict: Dictionary = data.get("boneRotationDeltas", {})

		if not hips_pos_dict.is_empty():
			var pos_idx := anim.add_track(Animation.TYPE_POSITION_3D)
			anim.track_set_path(pos_idx, NodePath("Hips"))
			var px: float = float(hips_pos_dict.get("x", 0.0))
			var py: float = float(hips_pos_dict.get("y", 1.0))
			var pz: float = float(hips_pos_dict.get("z", 0.0))
			anim.position_track_insert_key(pos_idx, 0.0, Vector3(px, py, pz))

		if not hips_rot_dict.is_empty():
			var rot_idx := anim.add_track(Animation.TYPE_ROTATION_3D)
			anim.track_set_path(rot_idx, NodePath("Hips"))
			var rx: float = float(hips_rot_dict.get("x", 0.0))
			var ry: float = float(hips_rot_dict.get("y", 0.0))
			var rz: float = float(hips_rot_dict.get("z", 0.0))
			var rw: float = float(hips_rot_dict.get("w", 1.0))
			anim.rotation_track_insert_key(rot_idx, 0.0, Quaternion(rx, ry, rz, rw))

		for b_name in bone_deltas_dict.keys():
			var q_dict: Dictionary = bone_deltas_dict[b_name]
			var rx: float = float(q_dict.get("x", 0.0))
			var ry: float = float(q_dict.get("y", 0.0))
			var rz: float = float(q_dict.get("z", 0.0))
			var rw: float = float(q_dict.get("w", 1.0))
			var ti := anim.add_track(Animation.TYPE_ROTATION_3D)
			anim.track_set_path(ti, NodePath(b_name))
			anim.rotation_track_insert_key(ti, 0.0, Quaternion(rx, ry, rz, rw))

	elif data.has("muscles"):
		# Unity HumanPose format. We cannot safely convert to AnimationPlayer tracks
		# without knowing the target skeleton's rest poses at this point.
		# Instead, store the raw data as metadata on the library so main.gd can
		# call apply_unity_pose_to_skeleton() directly once the avatar is ready.
		lib.set_meta("_unity_pose", data)
		# Add an empty placeholder animation so the library is not empty
		var placeholder := Animation.new()
		placeholder.length = 1.0
		placeholder.loop_mode = Animation.LOOP_LINEAR
		lib.add_animation(anim_name, placeholder)

	elif data.has("tracks"):
		var tracks: Array = data.get("tracks", [])
		for tr in tracks:
			var bone_name: String = tr.get("bone", "")
			if bone_name.is_empty(): continue
			var is_pos: bool = tr.get("type", "rotation") == "position"
			var tt := Animation.TYPE_POSITION_3D if is_pos else Animation.TYPE_ROTATION_3D
			var ti := anim.add_track(tt)
			anim.track_set_path(ti, NodePath(bone_name))

			var keys: Array = tr.get("keys", [])
			for key in keys:
				var t: float = float(key.get("time", 0.0))
				var val: Array = key.get("value", [])
				if is_pos and val.size() >= 3:
					anim.position_track_insert_key(ti, t, Vector3(float(val[0]), float(val[1]), float(val[2])))
				elif not is_pos and val.size() >= 4:
					anim.rotation_track_insert_key(ti, t, Quaternion(float(val[0]), float(val[1]), float(val[2]), float(val[3])))

	lib.add_animation(anim_name, anim)
	return lib

func _read_str16(sp: StreamPeerBuffer) -> String:
	var slen := sp.get_u16()
	if slen <= 0:
		return ""
	var res := sp.get_data(slen)
	if res.size() >= 2 and res[0] == OK:
		return (res[1] as PackedByteArray).get_string_from_utf8()
	return ""

func load_vault_anim_from_bytes(bytes: PackedByteArray) -> AnimationLibrary:
	last_rests = {}
	if bytes.is_empty():
		return null

	if bytes[0] == 0x7B: # ASCII '{' -> Raw JSON pose payload
		var txt := bytes.get_string_from_utf8()
		var json := JSON.new()
		if json.parse(txt) == OK:
			return load_json_anim_from_dict(json.data, "vault_pose")

	var sp := StreamPeerBuffer.new()
	sp.big_endian = false
	sp.data_array = bytes

	if sp.get_available_bytes() < 8:
		sp.data_array = PackedByteArray()
		return null

	var ver := sp.get_u32()
	if ver != 1:
		push_error("VRMLoader: unsupported vault track version " + str(ver))
		sp.data_array = PackedByteArray()
		return null

	var num_rests := sp.get_u16()
	for _r in range(num_rests):
		var bone_name := _read_str16(sp)
		var bx := Vector3(sp.get_float(), sp.get_float(), sp.get_float())
		var by := Vector3(sp.get_float(), sp.get_float(), sp.get_float())
		var bz := Vector3(sp.get_float(), sp.get_float(), sp.get_float())
		var org := Vector3(sp.get_float(), sp.get_float(), sp.get_float())
		last_rests[bone_name] = Transform3D(Basis(bx, by, bz), org)

	var lib := AnimationLibrary.new()
	var num_anims := sp.get_u16()
	for _a in range(num_anims):
		var anim_name := _read_str16(sp)
		var anim_len := sp.get_float()
		var loop_mode := sp.get_u8()
		var anim := Animation.new()
		anim.length = anim_len
		anim.loop_mode = loop_mode

		var num_tracks := sp.get_u16()
		for _t in range(num_tracks):
			var node_name := _read_str16(sp)
			var track_type := sp.get_u8()
			var interp_type := sp.get_u8()
			var key_count := sp.get_u32()

			var tt := Animation.TYPE_POSITION_3D if track_type == 0 else Animation.TYPE_ROTATION_3D
			var ti := anim.add_track(tt)
			anim.track_set_path(ti, NodePath(node_name))
			anim.track_set_interpolation_type(ti, interp_type)

			for _k in range(key_count):
				var kt := sp.get_float()
				if track_type == 0:
					var px := sp.get_float()
					var py := sp.get_float()
					var pz := sp.get_float()
					anim.position_track_insert_key(ti, kt, Vector3(px, py, pz))
				else:
					var qx := sp.get_float()
					var qy := sp.get_float()
					var qz := sp.get_float()
					var qw := sp.get_float()
					anim.rotation_track_insert_key(ti, kt, Quaternion(qx, qy, qz, qw))

		lib.add_animation(anim_name, anim)

	sp.data_array = PackedByteArray()
	return lib

func _collect_global_rests(n: Node, out: Dictionary) -> void:
	if n is Node3D: out[String(n.name)] = n.global_transform
	for c in n.get_children(): _collect_global_rests(c, out)

func _find_skeleton(n: Node) -> Skeleton3D:
	if n is Skeleton3D: return n
	for c in n.get_children():
		var r := _find_skeleton(c)
		if r: return r
	return null

func _resolve_bone(path: NodePath, target: Skeleton3D) -> Dictionary:
	var is_bone_track := path.get_subname_count() > 0
	var raw := String(path.get_subname(0)) if is_bone_track else String(path.get_name(path.get_name_count() - 1))
	var clean := raw.replace("mixamorig:", "").replace("mixamorig_", "")
	var candidates := [raw, clean]
	if BONE_ALIASES.has(clean): candidates.append(BONE_ALIASES[clean])
	for cand in candidates:
		if target.find_bone(cand) != -1:
			return {"src": raw, "tgt": cand, "bone_track": is_bone_track}
		for i in target.get_bone_count():
			if target.get_bone_name(i).to_lower() == String(cand).to_lower():
				return {"src": raw, "tgt": target.get_bone_name(i), "bone_track": is_bone_track}
	return {}

func retarget_to_skeleton(lib: AnimationLibrary, skeleton: Skeleton3D, anim_player: AnimationPlayer = null, rests: Dictionary = {}) -> void:
	var base: Node = null
	if anim_player:
		base = anim_player.get_node_or_null(anim_player.root_node)
	if base == null:
		base = skeleton.get_parent()
	var skel_path := base.get_path_to(skeleton)

	for anim_name in lib.get_animation_list():
		var src: Animation = lib.get_animation(anim_name)
		var dst := Animation.new()
		dst.length = src.length
		dst.loop_mode = src.loop_mode
		for i in src.get_track_count():
			var tt := src.track_get_type(i)
			if tt != Animation.TYPE_ROTATION_3D and tt != Animation.TYPE_POSITION_3D: continue
			var path := src.track_get_path(i)
			var info := _resolve_bone(path, skeleton)
			if info.is_empty(): continue
			var tgt_name: String = info["tgt"]
			if skeleton.find_bone(tgt_name) != -1:
				var ti := dst.add_track(tt)
				dst.track_set_path(ti, NodePath(str(skel_path) + ":" + tgt_name))
				dst.track_set_interpolation_type(ti, src.track_get_interpolation_type(i))
				for k in src.track_get_key_count(i):
					var t := src.track_get_key_time(i, k)
					if tt == Animation.TYPE_ROTATION_3D:
						var q: Quaternion = src.track_get_key_value(i, k)
						dst.rotation_track_insert_key(ti, t, q)
					else:
						var p: Vector3 = src.track_get_key_value(i, k)
						dst.position_track_insert_key(ti, t, p)
		print("[Retarget] ", anim_name, ": kept ", dst.get_track_count(), "/", src.get_track_count(), " tracks")
		lib.remove_animation(anim_name)
		lib.add_animation(anim_name, dst)

func _find_animation_player(node: Node) -> AnimationPlayer:
	if node is AnimationPlayer:
		return node
	for child in node.get_children():
		var found = _find_animation_player(child)
		if found:
			return found
	return null
