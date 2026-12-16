extends Node

var bridge
var earth := ShaderMaterial.new()
const SURFACE_SHADER := preload("res://earth.gdshader")
const ORBIT_SHADER := preload("res://orbit.gdshader")
var orbit_stamp := []
var canvas := SubViewport.new()
var screen := TextureRect.new()
var handles := {}
var screenshot_pending := false
var desktop
var clouds := SubViewport.new()
var cloud_mat := ShaderMaterial.new()
var cloud_stamp := []
var pose := {}
var depth := SubViewport.new()
var depth_mat := ShaderMaterial.new()
var last_geometry := []
var last_camera := []
var depth_stamp := []
var shared_depth_stamp := []
var shared_depth_texture := RID()
var shared_depth_id := 0
var auxiliary_depth := RID()
var air_stamp := []
var air_texture := RID()
var air_id := 0
var air_cache_available := true
var stable_frames := 0
var static_surface := SubViewport.new()
var static_mat := ShaderMaterial.new()
var static_stamp := []
var binding_version := 0
var trace_time := 0


func _ready() -> void:
	earth.shader = SURFACE_SHADER
	cloud_mat.shader = preload("res://cloud.gdshader")
	clouds.disable_3d = true
	clouds.transparent_bg = true
	clouds.render_target_update_mode = SubViewport.UPDATE_DISABLED
	clouds.add_child(depth)
	depth.disable_3d = true
	depth.transparent_bg = true
	depth.render_target_update_mode = SubViewport.UPDATE_DISABLED
	depth_mat.shader = preload("res://depth.gdshader")
	var depth_rect := ColorRect.new()
	depth.add_child(depth_rect)
	depth_rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	depth_rect.material = depth_mat
	cloud_mat.set_shader_parameter("t_depth",depth.get_texture())
	earth.set_shader_parameter("t_depth",depth.get_texture())
	var cloud_rect := ColorRect.new()
	clouds.add_child(cloud_rect)
	cloud_rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	cloud_rect.material = cloud_mat
	earth.set_shader_parameter("t_cloudLayer",clouds.get_texture())
	canvas.disable_3d = true
	canvas.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	add_child(canvas)
	canvas.add_child(static_surface)
	static_surface.add_child(clouds)
	static_surface.disable_3d = true
	static_surface.transparent_bg = true
	static_surface.render_target_update_mode = SubViewport.UPDATE_DISABLED
	static_mat.shader = earth.shader
	static_mat.set_shader_parameter("u_writeStatic",true)
	static_mat.set_shader_parameter("t_cloudLayer",clouds.get_texture())
	static_mat.set_shader_parameter("t_depth",depth.get_texture())
	var surface_rect := ColorRect.new()
	static_surface.add_child(surface_rect)
	surface_rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	surface_rect.material = static_mat
	earth.set_shader_parameter("t_static",static_surface.get_texture())
	var rect := ColorRect.new()
	canvas.add_child(rect)
	rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	rect.material = earth
	add_child(screen)
	screen.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	screen.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	screen.texture = canvas.get_texture()
	if Engine.has_singleton("EarthBridge"):
		bridge = Engine.get_singleton("EarthBridge")
	else:
		desktop = preload("res://desktop.gd").new()
		desktop.bind(earth)

func _process(dt: float) -> void:
	var size := Vector2i(get_viewport().get_visible_rect().size)
	if size.x < 1 or size.y < 1:
		return
	if not bridge:
		canvas.size = size
		desktop.draw(size)
		return
	var packet: Dictionary = JSON.parse_string(bridge.step(size.x, size.y))
	var orbital := bool(packet.get("orbital",false))
	var selected := ORBIT_SHADER if orbital else SURFACE_SHADER
	if earth.shader != selected:
		earth.shader = selected
		for key in handles:
			RenderingServer.material_set_param(earth.get_rid(),"t_"+key,handles[key])
		if air_texture.is_valid():
			RenderingServer.material_set_param(earth.get_rid(),"t_air",air_texture)
		earth.set_shader_parameter("t_cloudLayer",clouds.get_texture())
		earth.set_shader_parameter("t_static",static_surface.get_texture())
	for key in packet.get("textures", {}):
		binding_version += 1
		var t: Array = packet.textures[key]
		var rid := RID()
		if int(t[0]) > 0:
			rid = RenderingServer.texture_create_from_native_handle(
				RenderingServer.TEXTURE_TYPE_LAYERED if t[3] > 1 else RenderingServer.TEXTURE_TYPE_2D,
				int(t[4]), int(t[0]), int(t[1]), int(t[2]), 1, int(t[3]))
		RenderingServer.material_set_param(earth.get_rid(), "t_" + key, rid)
		RenderingServer.material_set_param(static_mat.get_rid(), "t_" + key, rid)
		RenderingServer.material_set_param(cloud_mat.get_rid(), "t_" + key, rid)
		if key in ["lights","nearMap","dem","solar"]:
			RenderingServer.material_set_param(depth_mat.get_rid(), "t_" + key, rid)
		if handles.has(key) and handles[key].is_valid():
			RenderingServer.free_rid(handles[key])
		handles[key] = rid
	for key in packet.get("uniforms", {}):
		var value = packet.uniforms[key]
		if value is Array:
			if value.size() == 4:
				value = Vector4(value[0], value[1], value[2], value[3])
			else:
				value = Vector3(value[0], value[1], value[2])
		elif key == "irMask":
			value = int(value)
		earth.set_shader_parameter("u_" + key,value)
		static_mat.set_shader_parameter("u_" + key,value)
		cloud_mat.set_shader_parameter("u_" + key,value)
		if key in ["eye","fwd","right","up","nearGrid","clearance","moonView","useGroundBounds"]:
			depth_mat.set_shader_parameter("u_" + key,value)
		pose[key] = value
	var target := Vector2i(Vector2(size) * float(packet.get("scale",1.0)))
	if target != canvas.size:
		canvas.size = target.max(Vector2i.ONE)
	var divisor := int(packet.get("cloudDivisor",0))
	earth.set_shader_parameter("u_separate",divisor>0)
	static_mat.set_shader_parameter("u_separate",divisor>0)
	if pose.has("eye"):
		var geometry := [pose.eye,pose.fwd,pose.right,pose.up,canvas.size,packet.get("terrainRevision",0),pose.clearance,pose.moonView,pose.terrainRate]
		var can_cache_air: bool = air_cache_available and not orbital and not packet.get("still",false) and canvas.size.x*canvas.size.y <= 3000000
		var shared: bool = can_cache_air and pose.clearance <= 80.0 and not packet.get("legacyDepth",false)
		if shared and shared_depth_stamp != geometry:
			shared = rebuild_shared_depth()
			if shared:
				shared_depth_stamp = geometry
		var use_depth: bool = not orbital and (shared or divisor > 0 or geometry == last_geometry)
		var depth_texture := shared_depth_texture if shared else depth.get_texture().get_rid()
		RenderingServer.material_set_param(earth.get_rid(),"t_depth",depth_texture)
		if auxiliary_depth != depth_texture:
			RenderingServer.material_set_param(static_mat.get_rid(),"t_depth",depth_texture)
			RenderingServer.material_set_param(cloud_mat.get_rid(),"t_depth",depth_texture)
			auxiliary_depth = depth_texture
		earth.set_shader_parameter("u_cachedDepth",use_depth)
		static_mat.set_shader_parameter("u_cachedDepth",use_depth)
		# The Godot viewport is drawn later. The native texture is ready now.
		var viewport_depth_ready: bool = depth_stamp == geometry
		if not shared and use_depth and geometry != depth_stamp:
			depth.size = canvas.size
			depth.render_target_update_mode = SubViewport.UPDATE_ONCE
			depth_stamp = geometry
		var camera := geometry.slice(0,5)
		stable_frames = mini(4,stable_frames+1) if last_camera == camera else 0
		last_camera = camera
		var use_air: bool = can_cache_air
		if use_air and (air_stamp.is_empty() or air_stamp[0] != geometry or air_stamp[2] != shared or pose.sun.distance_to(air_stamp[1]) > 0.00004):
			var depth_id := shared_depth_id if shared else 0
			if not shared and viewport_depth_ready:
				var depth_target := RenderingServer.viewport_get_texture(depth.get_viewport_rid())
				depth_id = RenderingServer.texture_get_native_handle(depth_target)
			use_air = rebuild_air_cache(depth_id)
			if use_air:
				air_stamp = [geometry,pose.sun,shared]
		earth.set_shader_parameter("u_cachedAir",use_air)
		static_mat.set_shader_parameter("u_cachedAir",use_air)
		last_geometry = geometry
		if divisor > 0:
			var grid := Vector2i(ceili(float(size.x)/divisor),ceili(float(size.y)/divisor))
			var stamp := [geometry,grid,packet.revision,pose.cloudBudget]
			if cloud_stamp.is_empty() or stamp != cloud_stamp[0] or pose.sun.distance_to(cloud_stamp[1]) > 0.00004:
				clouds.size = grid
				clouds.render_target_update_mode = SubViewport.UPDATE_ONCE
				cloud_stamp = [stamp,pose.sun]
		else:
			cloud_stamp.clear()
		# Only stable low-altitude pixels are reused. Water continues through
		# the live shader every frame so ripples and glints stay animated.
		var use_static: bool = not orbital and (divisor > 0 or pose.options.x < 0.5) and stable_frames >= 4 and not packet.get("still",false)
		earth.set_shader_parameter("u_readStatic",use_static)
		if packet.get("bench",false) and Time.get_ticks_msec() >= trace_time:
			trace_time = Time.get_ticks_msec()+4000
			print("EarthCache stable=",stable_frames," static=",use_static," depth=",use_depth," sharedDepth=",shared," air=",use_air," divisor=",divisor," versions=",packet.revision," bindings=",binding_version," size=",canvas.size)
		if use_static:
			var state := [geometry,cloud_stamp.duplicate(),pose.options.x,pose.options.y,pose.options.z,pose.waterQuality,pose.caustics,pose.marble,packet.get("orbitRevision",0),binding_version,pose.marker,pose.markerSize,pose.labelRect]
			# 0.1 texel at the equator of the 16K star map.
			var drift: float = 1.0 if static_stamp.is_empty() else absf(wrapf(pose.sidereal-static_stamp[1],-0.5,0.5))
			if static_stamp.is_empty() or static_stamp[0] != state or drift > 0.1/16384.0 or pose.sun.distance_to(static_stamp[2]) > 0.00004:
				static_surface.size = canvas.size
				static_surface.render_target_update_mode = SubViewport.UPDATE_ONCE
				static_stamp = [state,pose.sidereal,pose.sun]
		# Only reuse the full-resolution image when the orbit camera is stationary.
		# Limit solar and sky drift relative to the last rendered frame, so even
		# accelerated time invalidates it as soon as the lighting or stars move.
		var reuse := false
		if orbital and stable_frames >= 4 and not packet.get("still",false):
			var stamp := [geometry,pose.moon,pose.moonEye,pose.options.x,pose.options.z,pose.get("irMask",0),binding_version,packet.revision,pose.waterQuality,pose.marker,pose.markerSize,pose.labelRect]
			if not orbit_stamp.is_empty() and stamp == orbit_stamp[0]:
				reuse = pose.sun.distance_to(orbit_stamp[1]) < 0.00002 and absf(wrapf(pose.sidereal-orbit_stamp[2],-0.5,0.5)) < 0.05/16384.0
			if not reuse:
				orbit_stamp = [stamp,pose.sun,pose.sidereal]
		else:
			orbit_stamp.clear()
		canvas.render_target_update_mode = SubViewport.UPDATE_DISABLED if reuse else SubViewport.UPDATE_ALWAYS
	if packet.get("capture",false) and not screenshot_pending:
		screenshot_pending = true
		await RenderingServer.frame_post_draw
		var image := canvas.get_texture().get_image()
		bridge.captureImage(image.save_jpg_to_buffer(0.96) if image else PackedByteArray())
		screenshot_pending = false

func rebuild_shared_depth() -> bool:
	var result: PackedInt32Array = bridge.buildTerrainDepth(canvas.size.x,canvas.size.y)
	if result.is_empty():
		shared_depth_stamp.clear()
		return false
	if result[0] != shared_depth_id or not shared_depth_texture.is_valid():
		if shared_depth_texture.is_valid():
			RenderingServer.free_rid(shared_depth_texture)
		shared_depth_id = result[0]
		shared_depth_texture = RenderingServer.texture_create_from_native_handle(
			RenderingServer.TEXTURE_TYPE_2D,result[4],shared_depth_id,result[1],result[2],1,1)
	return shared_depth_texture.is_valid()

func rebuild_air_cache(depth_id: int) -> bool:
	var half_size := (canvas.size + Vector2i.ONE) / 2
	var result: PackedInt32Array = bridge.buildAirCache(depth_id,half_size.x,half_size.y)
	if result.is_empty():
		air_cache_available = false
		return false
	if result[0] != air_id or not air_texture.is_valid():
		if air_texture.is_valid():
			RenderingServer.free_rid(air_texture)
		air_id = result[0]
		air_texture = RenderingServer.texture_create_from_native_handle(
			RenderingServer.TEXTURE_TYPE_LAYERED,result[4],air_id,result[1],result[2],1,result[3])
		RenderingServer.material_set_param(earth.get_rid(),"t_air",air_texture)
		RenderingServer.material_set_param(static_mat.get_rid(),"t_air",air_texture)
	return air_texture.is_valid()

func _exit_tree() -> void:
	if shared_depth_texture.is_valid():
		RenderingServer.free_rid(shared_depth_texture)
	if air_texture.is_valid():
		RenderingServer.free_rid(air_texture)
	if bridge:
		bridge.releaseAirCache()
	for rid in handles.values():
		if rid.is_valid():
			RenderingServer.free_rid(rid)

func _input(event: InputEvent) -> void:
	if desktop:
		desktop.input(event)

