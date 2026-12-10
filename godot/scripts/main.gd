extends Control

const UkraineMap = preload("res://scripts/ukraine_map.gd")

const BG := Color("#0B0B0D")
const PANEL := Color("#17171B")
const GOLD := Color("#E9B949")
const WHITE := Color("#F5F2EA")
const MUTED := Color("#AAA69D")
const ALERT := Color("#D94B4B")
const SAFE := Color("#3A9D72")

const FEED_URL := "https://udwbrzpezggyhtapihvq.supabase.co/functions/v1/ukraine-alerts-shared"
const SUPABASE_PUBLISHABLE_KEY := "sb_publishable__bDuCvZn1mwhhgCGxvO59A_s8lc7-i4"
var feed_partial := false
var feed_stale := false
var last_updated := ""
var source_name := ""
var regions: Array = []
var user_lat := 50.6199
var user_lon := 26.2516
var has_user_location := false
var status_label: Label
var updated_label: Label
var region_list: VBoxContainer
var map_control
var map_detail_label: Label
var lat_input: LineEdit
var lon_input: LineEdit
var http: HTTPRequest
var refresh_timer: Timer

func _ready() -> void:
	_build_ui()
	_load_config()
	_show_no_source()

func _build_ui() -> void:
	var scroll := ScrollContainer.new()
	scroll.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	add_child(scroll)
	var page := VBoxContainer.new()
	page.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	page.add_theme_constant_override("separation", 14)
	scroll.add_child(page)
	var header := Label.new()
	header.text = "ТРИВОГА ДЛЯ УКРАЇНИ"
	header.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	header.add_theme_color_override("font_color", GOLD)
	header.add_theme_font_size_override("font_size", 25)
	page.add_child(header)
	var subtitle := Label.new()
	subtitle.text = "ОФІЦІЙНІ ПОВІДОМЛЕННЯ • БЕЗПЕКА ПОНАД УСЕ"
	subtitle.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	subtitle.add_theme_color_override("font_color", MUTED)
	subtitle.add_theme_font_size_override("font_size", 11)
	page.add_child(subtitle)
	var status_panel := _panel()
	page.add_child(status_panel)
	status_label = Label.new()
	status_label.text = "ДЖЕРЕЛО ДАНИХ НЕ ПІДКЛЮЧЕНО"
	status_label.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	status_label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	status_label.add_theme_color_override("font_color", GOLD)
	status_label.add_theme_font_size_override("font_size", 20)
	status_panel.add_child(status_label)
	updated_label = Label.new()
	updated_label.text = "Немає підтверджених актуальних даних"
	updated_label.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	updated_label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	updated_label.add_theme_color_override("font_color", MUTED)
	status_panel.add_child(updated_label)
	var refresh := Button.new()
	refresh.text = "ОНОВИТИ ДАНІ"
	_style_button(refresh, GOLD)
	refresh.pressed.connect(_request_feed)
	page.add_child(refresh)
	page.add_child(_heading("ІНТЕРАКТИВНА КАРТА УКРАЇНИ"))
	map_control = UkraineMap.new()
	map_control.connect("region_selected", Callable(self, "_on_map_region_selected"))
	page.add_child(map_control)
	var map_legend := Label.new()
	map_legend.text = "Червоний — тривога • зелений — відбій • жовтий — стан невідомий. Натисніть на область для деталей."
	map_legend.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	map_legend.add_theme_color_override("font_color", MUTED)
	page.add_child(map_legend)
	map_detail_label = Label.new()
	map_detail_label.text = "Оберіть область на карті."
	map_detail_label.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	map_detail_label.add_theme_color_override("font_color", GOLD)
	page.add_child(map_detail_label)

	page.add_child(_heading("СТАН ОБЛАСТЕЙ УКРАЇНИ"))
	region_list = VBoxContainer.new()
	region_list.add_theme_constant_override("separation", 8)
	page.add_child(region_list)
	page.add_child(_heading("МОЄ РОЗТАШУВАННЯ"))
	var location_note := Label.new()
	location_note.text = "Координати задаються добровільно. Відстань рахується лише до географічного центру області з офіційною тривогою, а не до повітряної цілі."
	location_note.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	location_note.add_theme_color_override("font_color", MUTED)
	page.add_child(location_note)
	lat_input = _line_edit("Широта, наприклад 50.6199")
	lon_input = _line_edit("Довгота, наприклад 26.2516")
	page.add_child(lat_input)
	page.add_child(lon_input)
	var save_location := Button.new()
	save_location.text = "ЗБЕРЕГТИ КООРДИНАТИ"
	_style_button(save_location, PANEL)
	save_location.pressed.connect(_save_location)
	page.add_child(save_location)
	page.add_child(_heading("АВТОМАТИЧНЕ ДЖЕРЕЛО ДАНИХ"))
	var api_note := Label.new()
	api_note.text = "Підключено спільний сервер ТРИВОГА UA. Персональний токен alerts.in.ua зберігається лише в секретах Supabase — у телефоні та APK його немає."
	api_note.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	api_note.add_theme_color_override("font_color", MUTED)
	page.add_child(api_note)
	var disclaimer := Label.new()
	disclaimer.text = "Застосунок не замінює сирени, ДСНС та повідомлення ОВА. Під час тривоги негайно прямуйте до укриття. Точні координати, курси та маршрути повітряних цілей не відображаються."
	disclaimer.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	disclaimer.add_theme_color_override("font_color", GOLD)
	page.add_child(disclaimer)
	http = HTTPRequest.new()
	http.timeout = 15.0
	add_child(http)
	http.request_completed.connect(_on_feed_completed)
	refresh_timer = Timer.new()
	refresh_timer.wait_time = 45.0
	refresh_timer.autostart = true
	add_child(refresh_timer)
	refresh_timer.timeout.connect(_request_feed)
	_request_feed()

func _panel() -> PanelContainer:
	var p := PanelContainer.new()
	p.add_theme_stylebox_override("panel", _style(PANEL, 14, 16))
	return p

func _style(color: Color, radius: int, padding: int) -> StyleBoxFlat:
	var s := StyleBoxFlat.new()
	s.bg_color = color
	s.corner_radius_top_left = radius
	s.corner_radius_top_right = radius
	s.corner_radius_bottom_left = radius
	s.corner_radius_bottom_right = radius
	s.content_margin_left = padding
	s.content_margin_right = padding
	s.content_margin_top = padding
	s.content_margin_bottom = padding
	return s

func _heading(value: String) -> Label:
	var l := Label.new()
	l.text = value
	l.add_theme_color_override("font_color", GOLD)
	l.add_theme_font_size_override("font_size", 17)
	return l

func _line_edit(placeholder: String) -> LineEdit:
	var e := LineEdit.new()
	e.placeholder_text = placeholder
	e.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	e.add_theme_color_override("font_color", WHITE)
	e.add_theme_stylebox_override("normal", _style(PANEL, 8, 10))
	e.add_theme_stylebox_override("focus", _style(PANEL, 8, 10))
	return e

func _style_button(button: Button, color: Color) -> void:
	button.custom_minimum_size.y = 48
	button.add_theme_color_override("font_color", WHITE if color == PANEL else BG)
	button.add_theme_stylebox_override("normal", _style(color, 10, 10))
	button.add_theme_stylebox_override("hover", _style(color.lightened(0.12), 10, 10))
	button.add_theme_stylebox_override("pressed", _style(color.darkened(0.12), 10, 10))

func _load_config() -> void:
	var cfg := ConfigFile.new()
	if cfg.load("user://settings.cfg") == OK:
		user_lat = float(cfg.get_value("location", "lat", 50.6199))
		user_lon = float(cfg.get_value("location", "lon", 26.2516))
		has_user_location = bool(cfg.get_value("location", "enabled", false))
	lat_input.text = str(user_lat)
	lon_input.text = str(user_lon)

func _save_location() -> void:
	if not lat_input.text.is_valid_float() or not lon_input.text.is_valid_float():
		updated_label.text = "Перевірте формат координат."
		return
	user_lat = float(lat_input.text)
	user_lon = float(lon_input.text)
	if absf(user_lat) > 90.0 or absf(user_lon) > 180.0:
		updated_label.text = "Координати поза допустимим діапазоном."
		return
	has_user_location = true
	var cfg := ConfigFile.new()
	cfg.load("user://settings.cfg")
	cfg.set_value("location", "lat", user_lat)
	cfg.set_value("location", "lon", user_lon)
	cfg.set_value("location", "enabled", true)
	cfg.save("user://settings.cfg")
	_render_regions()
	updated_label.text = "Координати збережено локально."

func _show_no_source() -> void:
	status_label.text = "ДЖЕРЕЛО ДАНИХ НЕ ПІДКЛЮЧЕНО"
	status_label.add_theme_color_override("font_color", GOLD)
	updated_label.text = "Стан тривог невідомий. Налаштуйте перевірене джерело."
	_clear_regions()
	_add_region_message("Немає актуальних даних. Це не означає, що тривоги немає.")

func _request_feed() -> void:
	if http == null or http.get_http_client_status() == HTTPClient.STATUS_REQUESTING:
		return
	var headers := PackedStringArray(["Accept: application/json", "apikey: " + SUPABASE_PUBLISHABLE_KEY])
	var err := http.request(FEED_URL, headers, HTTPClient.METHOD_GET)
	if err != OK:
		updated_label.text = "Не вдалося підключитися до сервера. Повторимо автоматично."

func _on_feed_completed(result: int, response_code: int, _headers: PackedStringArray, body: PackedByteArray) -> void:
	if result != HTTPRequest.RESULT_SUCCESS or response_code != 200:
		feed_stale = true
		updated_label.text = "Сервер недоступний (%d). Дані не підтверджені." % response_code
		return
	var parsed = JSON.parse_string(body.get_string_from_utf8())
	if typeof(parsed) != TYPE_DICTIONARY or not parsed.has("alerts") or typeof(parsed["alerts"]) != TYPE_ARRAY:
		feed_stale = true
		updated_label.text = "Невідомий формат відповіді. Стан невідомий."
		return
	feed_partial = bool(parsed.get("partial", false))
	feed_stale = bool(parsed.get("stale", false))
	if feed_stale:
		updated_label.text = "Джерело повідомило про застарілі дані. Перевірте офіційні сповіщення."
		return
	var active_by_region: Dictionary = {}
	for alert_data in parsed["alerts"]:
		if typeof(alert_data) != TYPE_DICTIONARY:
			continue
		var region_name := str(alert_data.get("location_oblast", alert_data.get("location_title", "")))
		if region_name.is_empty():
			continue
		var threat_names: Array[String] = []
		for threat in alert_data.get("threat_categories", []):
			threat_names.append(str(threat))
		active_by_region[region_name] = {"status": "alert", "threat_types": threat_names}
	regions = _build_region_statuses(active_by_region)
	var available := int(parsed.get("available_sources", 0))
	var configured := int(parsed.get("configured_sources", 0))
	source_name = "Спільний сервер • джерел: %d/%d" % [available, configured]
	last_updated = str(parsed.get("updated_at", Time.get_datetime_string_from_system(true)))
	updated_label.text = "%s • Оновлено: %s%s" % [source_name, last_updated, " • ЧАСТКОВІ ДАНІ" if feed_partial else ""]
	_render_regions()
func _build_region_statuses(active_by_region: Dictionary) -> Array:
	var directory := [
		["Вінницька область", 49.23, 28.47], ["Волинська область", 50.75, 25.34],
		["Дніпропетровська область", 48.46, 35.05], ["Донецька область", 48.02, 37.80],
		["Житомирська область", 50.25, 28.66], ["Закарпатська область", 48.62, 22.30],
		["Запорізька область", 47.84, 35.14], ["Івано-Франківська область", 48.92, 24.71],
		["Київська область", 50.45, 30.52], ["Кіровоградська область", 48.51, 32.26],
		["Луганська область", 48.57, 39.31], ["Львівська область", 49.84, 24.03],
		["Миколаївська область", 46.97, 31.99], ["Одеська область", 46.48, 30.73],
		["Полтавська область", 49.59, 34.55], ["Рівненська область", 50.62, 26.25],
		["Сумська область", 50.91, 34.80], ["Тернопільська область", 49.55, 25.59],
		["Харківська область", 49.99, 36.23], ["Херсонська область", 46.64, 32.62],
		["Хмельницька область", 49.42, 26.99], ["Черкаська область", 49.44, 32.06],
		["Чернівецька область", 48.29, 25.94], ["Чернігівська область", 51.50, 31.29],
		["м. Київ", 50.45, 30.52], ["Автономна Республіка Крим", 44.95, 34.10],
		["м. Севастополь", 44.62, 33.53]
	]
	var result: Array = []
	for entry in directory:
		var name: String = entry[0]
		var matched := {}
		for active_name in active_by_region.keys():
			if str(active_name).to_lower().contains(name.to_lower()) or name.to_lower().contains(str(active_name).to_lower()):
				matched = active_by_region[active_name]
				break
		var status := "alert" if not matched.is_empty() else ("unknown" if feed_partial else "all_clear")
		var types: Array = matched.get("threat_types", []) if not matched.is_empty() else []
		result.append({"name": name, "status": status, "threat_types": types, "centroid": {"lat": entry[1], "lon": entry[2]}})
	return result

func _clear_regions() -> void:
	for child in region_list.get_children():
		child.queue_free()

func _add_region_message(message: String) -> void:
	var l := Label.new()
	l.text = message
	l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	l.add_theme_color_override("font_color", MUTED)
	region_list.add_child(l)

func _render_regions() -> void:
	_clear_regions()
	if regions.is_empty():
		_add_region_message("Джерело не надало переліку областей.")
		return
	var alert_count := 0
	for item in regions:
		if typeof(item) != TYPE_DICTIONARY:
			continue
		var name := str(item.get("name", "Невідома область"))
		var state := str(item.get("status", "unknown"))
		var threats: Array = item.get("threat_types", [])
		var row := PanelContainer.new()
		row.add_theme_stylebox_override("panel", _style(PANEL, 8, 10))
		var line := VBoxContainer.new()
		row.add_child(line)
		var title := Label.new()
		title.text = name + " — " + _status_text(state)
		title.add_theme_color_override("font_color", ALERT if state == "alert" else (SAFE if state == "all_clear" else GOLD))
		line.add_child(title)
		var detail := Label.new()
		detail.text = "Категорія: " + _threat_text(threats)
		detail.add_theme_color_override("font_color", MUTED)
		line.add_child(detail)
		if state == "alert":
			alert_count += 1
			if has_user_location and item.has("centroid"):
				var center: Dictionary = item["centroid"]
				if center.has("lat") and center.has("lon"):
					var km := _distance_km(user_lat, user_lon, float(center["lat"]), float(center["lon"]))
					var distance_label := Label.new()
					distance_label.text = "До центру області: ≈ %.0f км (не до цілі)" % km
					distance_label.add_theme_color_override("font_color", GOLD)
					line.add_child(distance_label)
		region_list.add_child(row)
	if map_control != null:
		map_control.set_statuses(regions)
	status_label.text = "Є ТРИВОГИ У %d ОБЛАСТЯХ" % alert_count if alert_count > 0 else ("ЧАСТКОВІ ДАНІ • СТАН НЕ ВСІХ ОБЛАСТЕЙ ВІДОМИЙ" if feed_partial else "АКТИВНИХ ТРИВОГ НЕ ОТРИМАНО")
	status_label.add_theme_color_override("font_color", ALERT if alert_count > 0 else (GOLD if feed_partial else SAFE))

func _on_map_region_selected(region_name: String) -> void:
	var lookup_name := region_name
	if lookup_name == "Київ":
		lookup_name = "м. Київ"
	elif lookup_name == "Севастополь":
		lookup_name = "м. Севастополь"
	for item in regions:
		if str(item.get("name", "")) == lookup_name:
			map_detail_label.text = "%s — %s\nКатегорія: %s" % [region_name, _status_text(str(item.get("status", "unknown"))), _threat_text(item.get("threat_types", []))]
			return
	map_detail_label.text = region_name + " — статус не отримано."
func _status_text(state: String) -> String:
	match state:
		"alert": return "ПОВІТРЯНА ТРИВОГА"
		"all_clear": return "ВІДБІЙ"
		_: return "СТАТУС НЕВІДОМИЙ"

func _threat_text(types: Array) -> String:
	var labels: Array[String] = []
	for t in types:
		match str(t):
			"missile", "Ракетна загроза": labels.append("ракетна загроза")
			"ballistic", "Балістична загроза": labels.append("балістична загроза")
			"uav", "БпЛА": labels.append("БпЛА")
			"aviation": labels.append("авіаційна загроза")
			"Керована авіабомба": labels.append("керована авіабомба")
			"other", "Інша повітряна загроза": labels.append("інша загроза")
			_: labels.append("не уточнено")
	return ", ".join(labels) if not labels.is_empty() else "не уточнено"

func _distance_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
	var radius := 6371.0
	var dlat := deg_to_rad(lat2 - lat1)
	var dlon := deg_to_rad(lon2 - lon1)
	var a := sin(dlat / 2.0) * sin(dlat / 2.0) + cos(deg_to_rad(lat1)) * cos(deg_to_rad(lat2)) * sin(dlon / 2.0) * sin(dlon / 2.0)
	return radius * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
