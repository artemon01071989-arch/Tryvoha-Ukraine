extends Control

signal region_selected(region_name: String)

const BG := Color("#0B0B0D")
const BORDER := Color("#E9B949")
const DEFAULT_FILL := Color("#303038")
const ALERT_FILL := Color("#8F3038")
const SAFE_FILL := Color("#245E49")
const UNKNOWN_FILL := Color("#665326")
const TEXT_COLOR := Color("#F5F2EA")

const MIN_LON := 22.0
const MAX_LON := 40.5
const MIN_LAT := 43.5
const MAX_LAT := 53.0
const LON_FACTOR := 0.656

var features: Array = []
var region_statuses: Dictionary = {}
var map_scale := 1.0
var map_origin := Vector2.ZERO
var map_rect := Rect2()

func _ready() -> void:
	custom_minimum_size = Vector2(320, 430)
	size_flags_horizontal = Control.SIZE_EXPAND_FILL
	mouse_filter = Control.MOUSE_FILTER_STOP
	_load_geojson()
	queue_redraw()

func _load_geojson() -> void:
	var file := FileAccess.open("res://data/ukraine_oblasti.geojson", FileAccess.READ)
	if file == null:
		push_warning("Не вдалося відкрити GeoJSON меж областей.")
		return
	var parsed = JSON.parse_string(file.get_as_text())
	if typeof(parsed) != TYPE_DICTIONARY:
		return
	for feature in parsed.get("features", []):
		if typeof(feature) != TYPE_DICTIONARY:
			continue
		var properties: Dictionary = feature.get("properties", {})
		var geometry: Dictionary = feature.get("geometry", {})
		var rings: Array = geometry.get("coordinates", [])
		if rings.is_empty():
			continue
		features.append({
			"name": str(properties.get("name", "Невідома область")),
			"coordinates": rings[0]
		})

func set_statuses(items: Array) -> void:
	region_statuses.clear()
	for item in items:
		if typeof(item) != TYPE_DICTIONARY:
			continue
		var name := str(item.get("name", ""))
		if name == "м. Київ":
			name = "Київ"
		elif name == "м. Севастополь":
			name = "Севастополь"
		region_statuses[name] = item
	queue_redraw()

func _draw() -> void:
	draw_rect(Rect2(Vector2.ZERO, size), BG, true)
	if features.is_empty():
		draw_string(get_theme_default_font(), Vector2(12, 32), "Карта областей не завантажена", HORIZONTAL_ALIGNMENT_LEFT, -1, 13, TEXT_COLOR)
		return

	map_rect = Rect2(Vector2(8, 8), size - Vector2(16, 16))
	var projected_min_x := MIN_LON * LON_FACTOR
	var projected_max_x := MAX_LON * LON_FACTOR
	var scale_x := map_rect.size.x / (projected_max_x - projected_min_x)
	var scale_y := map_rect.size.y / (MAX_LAT - MIN_LAT)
	map_scale = minf(scale_x, scale_y)
	var content_size := Vector2((projected_max_x - projected_min_x) * map_scale, (MAX_LAT - MIN_LAT) * map_scale)
	map_origin = map_rect.position + (map_rect.size - content_size) * 0.5

	for feature in features:
		var name := str(feature.get("name", ""))
		var ring: Array = feature.get("coordinates", [])
		var polygon := PackedVector2Array()
		for coordinate in ring:
			if coordinate is Array and coordinate.size() >= 2:
				polygon.append(_geo_to_screen(float(coordinate[0]), float(coordinate[1])))
		if polygon.size() < 3:
			continue
		var status_info: Dictionary = region_statuses.get(name, {})
		var status := str(status_info.get("status", "unknown"))
		var fill := DEFAULT_FILL
		if status == "alert":
			fill = ALERT_FILL
		elif status == "all_clear":
			fill = SAFE_FILL
		else:
			fill = UNKNOWN_FILL if not region_statuses.is_empty() else DEFAULT_FILL
		draw_colored_polygon(polygon, fill)
		var outline := polygon.duplicate()
		outline.append(polygon[0])
		draw_polyline(outline, BORDER, 1.15, true)
		var center := _polygon_center(polygon)
		draw_string(get_theme_default_font(), center + Vector2(0, 3), _short_name(name), HORIZONTAL_ALIGNMENT_CENTER, -1, 8, TEXT_COLOR)
		if status == "alert":
			draw_string(get_theme_default_font(), center + Vector2(0, -7), "!", HORIZONTAL_ALIGNMENT_CENTER, -1, 13, Color("#FFD166"))

func _geo_to_screen(lon: float, lat: float) -> Vector2:
	var x := (lon * LON_FACTOR - MIN_LON * LON_FACTOR) * map_scale
	var y := (MAX_LAT - lat) * map_scale
	return map_origin + Vector2(x, y)

func _screen_to_geo(point: Vector2) -> Vector2:
	var lon := ((point.x - map_origin.x) / map_scale + MIN_LON * LON_FACTOR) / LON_FACTOR
	var lat := MAX_LAT - (point.y - map_origin.y) / map_scale
	return Vector2(lon, lat)

func _polygon_center(points: PackedVector2Array) -> Vector2:
	var total := Vector2.ZERO
	for point in points:
		total += point
	return total / float(maxi(points.size(), 1))

func _short_name(name: String) -> String:
	var clean := name.replace(" область", "")
	if clean == "Автономна Республіка Крим":
		return "КРИМ"
	if clean == "Севастополь":
		return "СЕВА"
	if clean == "Київ":
		return "КИЇВ"
	return clean.left(5).to_upper()

func _gui_input(event: InputEvent) -> void:
	if event is InputEventScreenTouch and event.pressed:
		_select_region_at(event.position)
	elif event is InputEventMouseButton and event.pressed and event.button_index == MOUSE_BUTTON_LEFT:
		_select_region_at(event.position)

func _select_region_at(point: Vector2) -> void:
	if map_scale <= 0.0 or not map_rect.has_point(point):
		return
	var geo := _screen_to_geo(point)
	for feature in features:
		var polygon := PackedVector2Array()
		for coordinate in feature.get("coordinates", []):
			if coordinate is Array and coordinate.size() >= 2:
				polygon.append(Vector2(float(coordinate[0]), float(coordinate[1])))
		if _point_in_polygon(geo, polygon):
			region_selected.emit(str(feature.get("name", "")))
			accept_event()
			return

func _point_in_polygon(point: Vector2, polygon: PackedVector2Array) -> bool:
	var inside := false
	var j := polygon.size() - 1
	for i in range(polygon.size()):
		var a := polygon[i]
		var b := polygon[j]
		if ((a.y > point.y) != (b.y > point.y)) and (point.x < (b.x - a.x) * (point.y - a.y) / ((b.y - a.y) + 0.000001) + a.x):
			inside = not inside
		j = i
	return inside
