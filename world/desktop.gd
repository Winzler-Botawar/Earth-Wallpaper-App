extends RefCounted

var data_dir := ProjectSettings.globalize_path("res://").path_join("../app/src/main/assets").simplify_path()
var longitude := 0.0
var orbit_epoch := 0.0
var latitude := 18.0
var altitude := 12400.0
var pitch := 0.0
var heading := 0.0
var shader: ShaderMaterial

# Read the identical ETC2 payload supplied to the Android streaming bridge.
func load_etc(folder: String, width: int, count: int) -> Texture2DArray:
	var slices: Array[Image] = []
	for i in count:
		var data := FileAccess.get_file_as_bytes(data_dir.path_join("%s/%d.etc" % [folder,i]))
		if data.is_empty():
			return null
		var mip_w := width >> 10
		var mip_h := 2048 >> 10
		while true:
			var bytes := maxi(1,ceili(mip_w/4.0))*maxi(1,ceili(mip_h/4.0))*8
			for k in range(bytes >> 3):
				data.append_array(data.slice(data.size()-8))
			if mip_w==1 and mip_h==1:
				break
			mip_w=maxi(1,mip_w>>1)
			mip_h=maxi(1,mip_h>>1)
		slices.append(Image.create_from_data(width,2048,true,Image.FORMAT_ETC2_RGB8,data))
	var texture := Texture2DArray.new()
	return texture if texture.create_from_images(slices)==OK else null

func bind(mat: ShaderMaterial) -> void:
	shader = mat
	var solar := FileAccess.get_file_as_bytes(data_dir.path_join("solar-transmission.bin"))
	shader.set_shader_parameter("t_solar",ImageTexture.create_from_image(Image.create_from_data(512,128,false,Image.FORMAT_RGBAH,solar)))
	shader.set_shader_parameter("t_day",load_etc("globe",4096,4))
	shader.set_shader_parameter("t_stars",load_etc("sky",2048,33))
	var bytes := FileAccess.get_file_as_bytes(data_dir.path_join("geography.bin")).decompress_dynamic(4096*2048*4,FileAccess.COMPRESSION_GZIP)
	var image := Image.create_from_data(4096,2048,false,Image.FORMAT_RGBA8,bytes)
	var geos: Array[Image]=[image.get_region(Rect2i(0,0,2048,2048)),image.get_region(Rect2i(2048,0,2048,2048))]
	var peak := FileAccess.get_file_as_bytes(data_dir.path_join("everest.bin")).decompress_dynamic(2048*2048*2,FileAccess.COMPRESSION_GZIP)
	var packed := PackedByteArray()
	var depths := FileAccess.get_file_as_bytes(data_dir.path_join("ocean-depth.bin")).decompress_dynamic(4096*2048,FileAccess.COMPRESSION_GZIP)
	packed.resize(2048*2048*4)
	for i in 2048*2048:
		var idx := (i >> 11)*4096+(i & 2047)
		packed[4*i]=depths[idx]
		packed[4*i+1]=depths[idx+2048]
		packed[4*i+2]=peak[2*i]
		packed[4*i+3]=peak[2*i+1]
	geos.append(Image.create_from_data(2048,2048,false,Image.FORMAT_RGBA8,packed))
	for part in geos:
		part.generate_mipmaps()
	var lights := Texture2DArray.new()
	lights.create_from_images(geos)
	shader.set_shader_parameter("t_lights",lights)
	image=Image.load_from_file(data_dir.path_join("Clouds.jpg"))
	image.resize(2048,1024)
	image.convert(Image.FORMAT_R8)
	var cloud:=Image.create_empty(2048,2048,false,Image.FORMAT_R8)
	for y in [0,1024]:
		cloud.blit_rect(image,Rect2i(0,0,2048,1024),Vector2i(0,y))
	cloud.generate_mipmaps()
	var clouds := Texture2DArray.new()
	var layers:Array[Image]=[cloud,cloud,cloud]
	clouds.create_from_images(layers)
	shader.set_shader_parameter("t_regionalIR",clouds)
	shader.set_shader_parameter("u_cloudBudget",1.0)
	shader.set_shader_parameter("u_waterQuality",1.0)
	shader.set_shader_parameter("u_caustics",1.0)
	var tm:=Time.get_unix_time_from_system()
	orbit_epoch=tm
	longitude=rad_to_deg(atan2(-sun(tm).x,sun(tm).z))+38

func sun(now: float) -> Vector3:
	var d:=now/86400.0-10957.5
	var g:=deg_to_rad(357.529+.98560028*d)
	var l:=deg_to_rad(280.459+.98564736*d+1.915*sin(g)+.020*sin(2*g))
	var e:=deg_to_rad(23.4393-3.563e-7*d)
	var ra:=atan2(cos(e)*sin(l),cos(l))-deg_to_rad(280.46061837+360.98564736629*d)
	var dec:=asin(sin(e)*sin(l))
	return Vector3(-cos(dec)*sin(ra),sin(dec),cos(dec)*cos(ra))

func moon(now: float) -> Vector3:
	var days := now/86400.0-10957.5
	var l := deg_to_rad(218.316448+13.17639648*days)
	var d := deg_to_rad(297.850192+12.19074912*days)
	var m := deg_to_rad(357.529109+0.98560028*days)
	var a := deg_to_rad(134.963396+13.06499295*days)
	var f := deg_to_rad(93.272095+13.22935024*days)
	var longitude := l + (PI/180.0)*(6.289*sin(a) + 1.274*sin(2*d-a) + 0.658*sin(2*d) + 0.214*sin(2*a) - 0.186*sin(m) - 0.114*sin(2*f) + 0.059*sin(2*d-2*a) + 0.057*sin(2*d-m-a) + 0.053*sin(2*d+a) + 0.046*sin(2*d-m))
	var latitude := (PI/180.0)*(5.128*sin(f) + 0.280*sin(a+f) + 0.277*sin(a-f) + 0.173*sin(2*d-f) + 0.055*sin(2*d-a+f) + 0.046*sin(2*d-a-f) + 0.033*sin(2*d+f) + 0.017*sin(2*a+f))
	var distance := 385000.56 - 20905*cos(a) - 3699*cos(2*d-a) - 2956*cos(2*d) - 570*cos(2*a) + 246*cos(2*a-2*d) - 205*cos(m-2*d) - 171*cos(a+2*d) - 152*cos(a+m-2*d)
	var obliquity := (PI/180.0)*(23.4393 - 0.0000003563*days)
	var x := cos(latitude)*cos(longitude)
	var y := cos(latitude)*sin(longitude)*cos(obliquity)-sin(latitude)*sin(obliquity)
	var z := cos(latitude)*sin(longitude)*sin(obliquity)+sin(latitude)*cos(obliquity)
	var hour := atan2(y,x)-(PI/180.0)*(280.46061837+360.98564736629*days)
	var equator := Vector2(x,y).length()*distance
	return Vector3(-equator*sin(hour),z*distance,equator*cos(hour))

func draw(size: Vector2i) -> void:
	var tm:=Time.get_unix_time_from_system()
	var lat:=deg_to_rad(latitude)
	var lon:=deg_to_rad(longitude-(tm-orbit_epoch)*360.98564736629/86400.0)
	var radial:=Vector3(-cos(lat)*sin(lon),sin(lat),cos(lat)*cos(lon))
	var east:=Vector3(-cos(lon),0,-sin(lon))
	var north:=east.cross(radial)
	var fwd:=(-radial).rotated(north,heading).rotated(east,pitch)
	var right:=east.rotated(north,heading).rotated(east,pitch)
	shader.set_shader_parameter("u_clearance",altitude)
	shader.set_shader_parameter("u_eye",radial*(6371+altitude))
	shader.set_shader_parameter("u_fwd",fwd)
	shader.set_shader_parameter("u_right",right*.435*size.aspect())
	shader.set_shader_parameter("u_up",fwd.cross(right)*.435)
	shader.set_shader_parameter("u_sun",sun(tm))
	shader.set_shader_parameter("u_moon",moon(tm))
	shader.set_shader_parameter("u_moonEye",radial*(6371+altitude)-moon(tm))
	shader.set_shader_parameter("u_sidereal",fmod((280.46061837+360.98564736629*(tm/86400.0-10957.5))/360.0,1.0))
	shader.set_shader_parameter("u_options",Vector4(1,1,1,fmod(tm,8192)))

func input(event: InputEvent) -> void:
	if event is InputEventMouseButton and event.pressed:
		if event.button_index==MOUSE_BUTTON_WHEEL_UP:
			altitude=maxf(0,(altitude+.008)*.8-.008)
		if event.button_index==MOUSE_BUTTON_WHEEL_DOWN:
			altitude=minf(43000,(altitude+.008)/.8-.008)
	if event is InputEventMouseMotion:
		if event.button_mask & MOUSE_BUTTON_MASK_LEFT:
			longitude-=event.relative.x*.15*minf(1,(altitude+.0017)/6371)
			latitude=clampf(latitude+event.relative.y*.15*minf(1,(altitude+.0017)/6371),-89.99,89.99)
		if event.button_mask & MOUSE_BUTTON_MASK_RIGHT:
			heading+=event.relative.x*.005
			pitch=clampf(pitch-event.relative.y*.005,-PI/2,PI/2)
