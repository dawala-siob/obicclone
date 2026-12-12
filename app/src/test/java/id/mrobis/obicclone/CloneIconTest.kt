package id.mrobis.obicclone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloneIconTest {

    @Test
    fun `centerSquareCrop crops wide image from center`() {
        assertEquals(IconCrop(left = 100, top = 0, size = 400), centerSquareCrop(600, 400))
    }

    @Test
    fun `centerSquareCrop crops tall image from center`() {
        assertEquals(IconCrop(left = 0, top = 150, size = 300), centerSquareCrop(300, 600))
    }

    @Test
    fun `centerSquareCrop keeps square image`() {
        assertEquals(IconCrop(left = 0, top = 0, size = 512), centerSquareCrop(512, 512))
    }

    @Test
    fun `normalizedBadgeText trims uppercases and limits to two chars`() {
        assertEquals("UA", normalizedBadgeText(" ua "))
        assertEquals("A", normalizedBadgeText("a"))
        assertEquals("", normalizedBadgeText("  "))
        assertEquals("12", normalizedBadgeText("123"))
    }

    @Test
    fun `classifyIconResourcePath recognises raster xml and obfuscated paths`() {
        assertEquals(IconResourceKind.RASTER, classifyIconResourcePath("res/mipmap/ic.png"))
        assertEquals(IconResourceKind.RASTER, classifyIconResourcePath("res/a.webp"))
        assertEquals(IconResourceKind.RASTER, classifyIconResourcePath("res/a.JPG"))
        assertEquals(IconResourceKind.XML, classifyIconResourcePath("res/mipmap-anydpi/ic.xml"))
        assertEquals(IconResourceKind.OTHER, classifyIconResourcePath("res/Ab"))
        assertEquals(IconResourceKind.OTHER, classifyIconResourcePath("res/drawable/ic"))
    }

    @Test
    fun `looksLikeRasterImage sniffs magic bytes`() {
        assertTrue(
            looksLikeRasterImage(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A),
            ),
        )
        assertTrue(looksLikeRasterImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertFalse(looksLikeRasterImage(byteArrayOf(0x03, 0x00, 0x08, 0x00)))
        assertFalse(looksLikeRasterImage(byteArrayOf()))
    }

    @Test
    fun `buildBatchCloneSpecs carries marker badge and icon into every spec`() {
        val specs = buildBatchCloneSpecs(
            originalPackage = "id.mrobis.siobipos",
            originalLabel = "SIOBI POS",
            customLabelInput = "SIOBI POS",
            customPackageInput = "id.mrobis.siobipos.clone1",
            count = 3,
            existingPackages = emptySet(),
            selectedMarker = CloneMarkerColor.RED,
            iconPath = "/cache/picked.img",
        )
        assertEquals(
            listOf(CloneMarkerColor.RED, CloneMarkerColor.GREEN, CloneMarkerColor.BLUE),
            specs.map { it.markerColor },
        )
        assertEquals(listOf("1", "2", "3"), specs.map { it.badgeText })
        assertTrue(specs.all { it.iconPath == "/cache/picked.img" })
    }

    @Test
    fun `buildBatchCloneSpecs single clone keeps chosen marker and badge`() {
        val specs = buildBatchCloneSpecs(
            originalPackage = "id.mrobis.siobipos",
            originalLabel = "SIOBI POS",
            customLabelInput = "SIOBI POS Unit A",
            customPackageInput = "id.mrobis.siobipos.unita",
            count = 1,
            existingPackages = emptySet(),
            selectedMarker = CloneMarkerColor.PURPLE,
            badgeText = " ua ",
            iconPath = "/cache/unit-a.img",
        )
        assertEquals(1, specs.size)
        assertEquals(CloneMarkerColor.PURPLE, specs[0].markerColor)
        assertEquals("UA", specs[0].badgeText)
        assertEquals("/cache/unit-a.img", specs[0].iconPath)
    }
}
