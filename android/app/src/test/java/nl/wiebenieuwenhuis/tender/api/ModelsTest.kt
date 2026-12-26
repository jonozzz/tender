package nl.wiebenieuwenhuis.tender.api

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelsTest {
    @Test fun servedMediaPathStripsDockerAndCustomRoots() {
        assertEquals("clips/review/thumb-front-1.webp", servedMediaPath("/media/frigate/clips/review/thumb-front-1.webp"))
        assertEquals("clips/review/thumb-front-1.webp", servedMediaPath("/var/lib/frigate/clips/review/thumb-front-1.webp"))
        assertEquals("exports/front_1.mp4", servedMediaPath("/media/frigate/exports/front_1.mp4"))
        assertEquals("exports/front_1.mp4", servedMediaPath("/var/lib/frigate/exports/front_1.mp4"))
        assertEquals("exports/front_1.mp4", servedMediaPath("/srv/clips/frigate/exports/front_1.mp4"))
        assertEquals("clips/review/thumb.webp", servedMediaPath("/srv/exports/frigate/clips/review/thumb.webp"))
        assertEquals("clips/review/thumb.webp", servedMediaPath("/clips/review/thumb.webp"))
        assertEquals("clips/review/thumb.webp", servedMediaPath("clips/review/thumb.webp"))
        assertEquals("exports/front_1.webp", FrigateExport.servedPath("/var/lib/frigate/exports/front_1.webp"))
    }

    @Test fun reviewItemThumbnailPathHandlesCustomRootAndEmpty() {
        fun item(thumbPath: String?) = ReviewItem(
            id = "1", camera = "front", startTime = 0.0, endTime = 1.0, severity = Severity.Alert,
            thumbPath = thumbPath, detections = emptyList(), objects = emptyList(), subLabels = emptyList(),
            zones = emptyList(), audio = emptyList(), thumbTime = null, metadata = null, hasBeenReviewed = false,
        )
        assertEquals("clips/review/thumb-front-1.webp", item("/var/lib/frigate/clips/review/thumb-front-1.webp").thumbnailPath)
        assertNull(item("").thumbnailPath)
        assertNull(item(null).thumbnailPath)
    }

    @Test fun statsStorageFindsRecordingsAndLabelsCustomRoots() {
        val nixos = FrigateStats(FrigateJson.parseToJsonElement("""
            {
              "service": {
                "storage": {
                  "/var/lib/frigate/recordings": { "total": 1000.0, "used": 400.0 },
                  "/var/lib/frigate/clips": { "total": 1000.0, "used": 50.0 },
                  "/var/cache/frigate": { "total": 500.0, "used": 10.0 },
                  "/dev/shm": { "total": 256.0, "used": 64.0 }
                }
              }
            }
        """.trimIndent()) as JsonObject)
        assertEquals(StorageStats(1000.0, 400.0), nixos.recordingStorage)
        assertEquals("recordings", nixos.storageLabel("/var/lib/frigate/recordings"))
        assertEquals("clips", nixos.storageLabel("/var/lib/frigate/clips"))
        assertEquals("/var/cache/frigate", nixos.storageLabel("/var/cache/frigate"))
        assertEquals("/dev/shm", nixos.storageLabel("/dev/shm"))

        val rootRecordings = FrigateStats(FrigateJson.parseToJsonElement("""
            {
              "service": {
                "storage": {
                  "/recordings": { "total": 500.0, "used": 100.0 },
                  "/dev/shm": { "total": 256.0, "used": 64.0 }
                }
              }
            }
        """.trimIndent()) as JsonObject)
        assertEquals(StorageStats(500.0, 100.0), rootRecordings.recordingStorage)
        assertEquals("/dev/shm", rootRecordings.storageLabel("/dev/shm"))
    }

    private fun json(text: String): JsonObject = FrigateJson.parseToJsonElement(text.trimIndent()) as JsonObject

    @Test fun cameraDisplayNameUsesFriendlyNameAndFallsBackWhenBlankOrAbsent() {
        val named = CameraConfig.from("front_door", json("""{ "friendly_name": "Voordeur" }"""))
        assertEquals("Voordeur", named.displayName)
        val blank = CameraConfig.from("front_door", json("""{ "friendly_name": "   " }"""))
        assertEquals("Front door", blank.displayName)
        val absent = CameraConfig.from("front_door", json("""{ "zones": {} }"""))
        assertEquals("Front door", absent.displayName)
    }

    @Test fun zoneNameFromCameraUsesFriendlyNameAndFallsBack() {
        val named = CameraConfig.from("front_door", json("""
            { "zones": { "side_yard": { "friendly_name": "Oprit" } } }
        """))
        assertEquals("Oprit", Format.zoneName(named, "side_yard"))
        val blank = CameraConfig.from("front_door", json("""
            { "zones": { "side_yard": { "friendly_name": "   " } } }
        """))
        assertEquals("Side yard", Format.zoneName(blank, "side_yard"))
        val absent = CameraConfig.from("front_door", json("""
            { "zones": { "side_yard": {} } }
        """))
        assertEquals("Side yard", Format.zoneName(absent, "side_yard"))
        val noZones = CameraConfig.from("front_door", json("""{ "name": "front_door" }"""))
        assertEquals("Side yard", Format.zoneName(noZones, "side_yard"))
        assertEquals("Side yard", Format.zoneName(null, "side_yard"))
    }

    @Test fun zoneNameAcrossCamerasUsesFirstFriendlyNameAndFallsBack() {
        val first = CameraConfig.from("front_door", json("""
            { "zones": { "driveway": { "friendly_name": "Oprit" } } }
        """))
        val second = CameraConfig.from("back_yard", json("""
            { "zones": { "driveway": { "friendly_name": "Andere" } } }
        """))
        val withoutZone = CameraConfig.from("garage", json("""{ "name": "garage" }"""))
        assertEquals("Oprit", Format.zoneName(listOf(first, second), "driveway"))
        assertEquals("Andere", Format.zoneName(listOf(withoutZone, second), "driveway"))
        assertEquals("Driveway", Format.zoneName(emptyList<CameraConfig>(), "driveway"))
    }

    @Test fun zoneNameFromRootConfigUsesFriendlyNameAndFallsBack() {
        val root = json("""
            {
              "cameras": {
                "front_door": { "zones": { "side_yard": { "friendly_name": "Oprit" } } },
                "blank_zone": { "zones": { "side_yard": { "friendly_name": "   " } } }
              }
            }
        """)
        assertEquals("Oprit", Format.zoneName(root, "front_door", "side_yard"))
        assertEquals("Side yard", Format.zoneName(root, "blank_zone", "side_yard"))
        assertEquals("Side yard", Format.zoneName(root, "unknown", "side_yard"))
        assertEquals("Side yard", Format.zoneName(root, null, "side_yard"))
        assertEquals("Side yard", Format.zoneName(null, "front_door", "side_yard"))
        assertEquals("Side yard", Format.zoneName(json("{}"), "front_door", "side_yard"))
    }

    @Test fun zonesThatShareANameGetTheirCameraBehindIt() {
        val door = CameraConfig.from("voordeur", json("""{ "zones": { "Voordeur": {}, "pad": {} } }"""))
        val bell = CameraConfig.from("deurbel", json("""{ "zones": { "voordeur_deurbel": { "friendly_name": "Voordeur" } } }"""))
        assertEquals(listOf("pad" to "Pad", "voordeur_deurbel" to "Voordeur (Deurbel)", "Voordeur" to "Voordeur (Voordeur)"),
            Format.zoneNames(listOf(door, bell)).toList())
        // Nothing to tell apart with only one of the cameras in the list.
        assertEquals(mapOf("voordeur_deurbel" to "Voordeur"), Format.zoneNames(listOf(bell)))
        // The same zone on two cameras is one filter option, so it needs no camera.
        val other = CameraConfig.from("achterdeur", json("""{ "zones": { "pad": {} } }"""))
        assertEquals(mapOf("pad" to "Pad", "Voordeur" to "Voordeur"), Format.zoneNames(listOf(door, other)))
    }

    @Test fun chosenZonesAreNamedAsInTheirList() {
        val lists = listOf(mapOf("a" to "Oprit (Carport)"), mapOf("a" to "Oprit", "b" to "Achter"))
        assertEquals("Achter, Oprit (Carport)", Format.zonesTitle(setOf("a", "b"), lists))
        assertEquals("Side yard", Format.zonesTitle(setOf("side_yard"), lists))
    }
}
