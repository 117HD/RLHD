package rs117.hd.tests;

import org.junit.Assert;
import org.junit.Test;
import rs117.hd.config.SeasonalTheme;
import rs117.hd.scene.ModelOverrideManager;
import rs117.hd.scene.tile_overrides.TileOverride;

public class VanillaStyleTest {
	@Test
	public void testModelOverrideGating() {
		var winter = SeasonalTheme.WINTER;
		// Default style is unchanged
		Assert.assertTrue(ModelOverrideManager.isOverrideAllowed(null, winter, false));
		Assert.assertTrue(ModelOverrideManager.isOverrideAllowed(winter, winter, false));
		Assert.assertFalse(ModelOverrideManager.isOverrideAllowed(SeasonalTheme.AUTUMN, winter, false));
		// Vanilla style only keeps matching seasonal overrides
		Assert.assertFalse(ModelOverrideManager.isOverrideAllowed(null, winter, true));
		Assert.assertTrue(ModelOverrideManager.isOverrideAllowed(winter, winter, true));
		Assert.assertFalse(ModelOverrideManager.isOverrideAllowed(SeasonalTheme.AUTUMN, winter, true));
	}

	@Test
	public void testSeasonalTileOverrideNames() {
		Assert.assertTrue(TileOverride.isSeasonalName("WINTER_GRASS"));
		Assert.assertTrue(TileOverride.isSeasonalName("AUTUMN_GRASS"));
		Assert.assertFalse(TileOverride.isSeasonalName("GRASS_1"));
		Assert.assertFalse(TileOverride.isSeasonalName(null));
	}
}
