package com.frmln.editor

import com.frmln.imaging.BrandingConfig
import com.frmln.imaging.EditRecipe
import com.frmln.imaging.SourceMode
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeTest {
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
}
