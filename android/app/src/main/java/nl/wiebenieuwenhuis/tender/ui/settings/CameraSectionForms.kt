package nl.wiebenieuwenhuis.tender.ui.settings

import kotlinx.serialization.json.JsonObject
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.get

// Birdseye, live playback, timestamp style and ONVIF: the camera sections of Frigate's settings
// that are not about detecting, for all cameras or one, as Frigate's web interface has them.

object CameraSections {
    private val label: (String) -> String = { Format.labelName(it) }
    private val zoneName: (String) -> String = { Format.prettyName(it) }

    /** When a camera shows in Birdseye. Frigate 0.18 has one mode; later versions a list of activities. */
    private fun birdseyeMode(config: JsonObject): ConfigField {
        if (config["birdseye"]["modes"] != null) {
            val titles = mapOf("all_objects" to L(R.string.settings_objects), "alerts" to L(R.string.settings_alerts),
                "detections" to L(R.string.settings_detections), "motion" to L(R.string.review_motion), "continuous" to L(R.string.always))
            return ConfigField("modes", L(R.string.cam_activity),
                FieldKind.Labels(titles.keys.toList()) { titles[it] ?: Format.prettyName(it) }, footer = L(R.string.cam_activity_footer))
        }
        return ConfigField("mode", L(R.string.cam_show_camera),
            FieldKind.Choice(listOf("objects" to L(R.string.cam_with_objects), "motion" to L(R.string.cam_with_motion),
                "continuous" to L(R.string.always))),
            defaultText = "objects")
    }

    /** Encoding quality of an mpeg1 stream, as Frigate counts it. */
    private fun quality() = ConfigField("quality", L(R.string.settings_quality), FieldKind.Number("", 1.0, 1.0, 31.0),
        footer = L(R.string.cam_quality_footer), restart = true, defaultNumber = 8.0)

    fun spec(section: String, camera: String?): FormSpec = when (section) {
        "birdseye" -> FormSpec(L(R.string.cam_birdseye), L(R.string.cam_birdseye_intro)) { config ->
            val groups = mutableListOf(ConfigGroup(fields = listOf(
                ConfigField("enabled", L(R.string.cam_birdseye), FieldKind.Toggle, restart = camera == null, defaultBool = true),
                birdseyeMode(config),
            )))
            // The rest is for the view as a whole.
            if (camera == null) {
                groups.add(ConfigGroup(fields = listOf(
                    ConfigField("inactivity_threshold", L(R.string.cam_hide_after), FieldKind.Number("s", 5.0, 1.0, 3600.0), defaultNumber = 30.0),
                    ConfigField("restream", L(R.string.cam_restream), FieldKind.Toggle, footer = L(R.string.cam_restream_footer), restart = true),
                )))
                groups.add(ConfigGroup(L(R.string.settings_picture), listOf(
                    ConfigField("width", L(R.string.cam_width), FieldKind.Number("px", 40.0, 320.0, 3840.0), restart = true, defaultNumber = 1280.0),
                    ConfigField("height", L(R.string.cam_height), FieldKind.Number("px", 40.0, 180.0, 2160.0), restart = true, defaultNumber = 720.0),
                    quality(),
                )))
            }
            groups
        }
        "live" -> FormSpec(L(R.string.cam_live_playback), L(R.string.cam_live_intro)) { _ ->
            listOf(ConfigGroup(fields = listOf(
                ConfigField("height", L(R.string.cam_height), FieldKind.Number("px", 40.0, 120.0, 2160.0),
                    footer = L(R.string.cam_height_footer), restart = true, defaultNumber = 720.0),
                quality(),
            )))
        }
        "timestamp_style" -> FormSpec(L(R.string.cam_timestamp_style), L(R.string.cam_timestamp_intro)) { _ ->
            fun color(path: String, title: Int) = ConfigField("color.$path", L(title), FieldKind.Number("", 5.0, 0.0, 255.0),
                footer = if (path == "blue") L(R.string.cam_color_footer) else null, defaultNumber = 255.0)
            listOf(
                ConfigGroup(fields = listOf(
                    ConfigField("position", L(R.string.cam_position), FieldKind.Choice(listOf(
                        "tl" to L(R.string.cam_top_left), "tr" to L(R.string.cam_top_right),
                        "bl" to L(R.string.cam_bottom_left), "br" to L(R.string.cam_bottom_right))), defaultText = "tl"),
                    ConfigField("format", L(R.string.cam_format), FieldKind.Text("%m/%d/%Y %H:%M:%S"), footer = L(R.string.cam_format_footer)),
                    ConfigField("thickness", L(R.string.cam_thickness), FieldKind.Number("", 1.0, 1.0, 10.0), defaultNumber = 2.0),
                )),
                ConfigGroup(L(R.string.cam_color), listOf(color("red", R.string.cam_red), color("green", R.string.cam_green), color("blue", R.string.cam_blue))),
            )
        }
        "onvif" -> FormSpec(L(R.string.cam_onvif), L(R.string.cam_onvif_intro)) { config ->
            val zones = ServerSections.zones(config, camera)
            val on = "autotracking.enabled"
            listOf(
                ConfigGroup(L(R.string.settings_connection), listOf(
                    ConfigField("host", L(R.string.cam_host), FieldKind.Text(L(R.string.cam_host_placeholder))),
                    ConfigField("port", L(R.string.cam_port), FieldKind.Number("", 1.0, 1.0, 65535.0), defaultNumber = 8000.0),
                    ConfigField("user", L(R.string.settings_username), FieldKind.Text("")),
                    ConfigField("password", L(R.string.settings_password), FieldKind.Password),
                    ConfigField("profile", L(R.string.profile), FieldKind.Text(L(R.string.automatic))),
                    ConfigField("tls_insecure", L(R.string.cam_tls_insecure), FieldKind.Toggle),
                    ConfigField("ignore_time_mismatch", L(R.string.cam_ignore_time), FieldKind.Toggle),
                )),
                ConfigGroup(L(R.string.cam_autotracking), listOf(
                    ConfigField(on, L(R.string.cam_autotracking), FieldKind.Toggle, footer = L(R.string.cam_autotracking_footer)),
                    ConfigField("autotracking.track", L(R.string.settings_track), FieldKind.Labels(ServerSections.objectLabels(config), label), shownWhen = on),
                    ConfigField("autotracking.required_zones", L(R.string.cam_start_zones), FieldKind.Labels(zones, zoneName),
                        footer = L(if (zones.isEmpty()) R.string.cam_start_zones_none else R.string.cam_start_zones_footer), shownWhen = on),
                    ConfigField("autotracking.zooming", L(R.string.zoom), FieldKind.Choice(listOf(
                        "disabled" to L(R.string.settings_off), "absolute" to L(R.string.cam_absolute), "relative" to L(R.string.cam_relative))),
                        footer = L(R.string.cam_zoom_footer), defaultText = "disabled", shownWhen = on),
                    ConfigField("autotracking.zoom_factor", L(R.string.cam_zoom_factor), FieldKind.Number("", 0.05, 0.1, 0.75),
                        footer = L(R.string.cam_zoom_factor_footer), defaultNumber = 0.3, shownWhen = on),
                    ConfigField("autotracking.return_preset", L(R.string.cam_return_preset), FieldKind.Text("home"), defaultText = "home", shownWhen = on),
                    ConfigField("autotracking.timeout", L(R.string.cam_return_after), FieldKind.Number("s", 1.0, 0.0, 600.0), defaultNumber = 10.0, shownWhen = on),
                    ConfigField("autotracking.calibrate_on_startup", L(R.string.cam_calibrate), FieldKind.Toggle,
                        footer = L(R.string.cam_calibrate_footer), restart = true, shownWhen = on),
                )),
            )
        }
        else -> FormSpec(Format.prettyName(section)) { _ -> emptyList() }
    }
}
