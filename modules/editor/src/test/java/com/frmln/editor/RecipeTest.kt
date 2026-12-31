package com.frmln.editor

import com.frmln.imaging.BrandingConfig
import com.frmln.imaging.EditRecipe
import com.frmln.imaging.SourceMode
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeTest {
    @Test
    fun reorderingSwapsCellsWithoutLosingTools() {
        val original = listOf("Light", "Detail", "Crop")
        assertEquals(listOf("Crop", "Detail", "Light"), swapTools(original, 0, 2))
        assertEquals(original, swapTools(original, 0, -1))
        assertEquals(original, swapTools(swapTools(original, 0, 1), 1, 0))
    }

    @Test
    fun restore() {
        val recipe =
            EditRecipe(
                mode = SourceMode.DNG_JPG_FUSED,
                values = mapOf("Exposure" to -1.25f),
                branding = BrandingConfig(showLocation = true, customSignature = "Photographer"),
                factor = 1.5f,
                turns = 2,
            )
        assertEquals(recipe, EditRecipe.parse(recipe.json()))
    }

    @Test
    fun legacyDotTechWatermarkParsesAsMonoPro() {
        val recipe = EditRecipe()
        val legacy = recipe.json().replace("\"MONO_PRO\"", "\"DOT_TECH\"")
        assertEquals(recipe.branding, EditRecipe.parse(legacy).branding)
    }
}
