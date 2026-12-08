package rs117.hd.tests;

import java.util.HashSet;
import java.util.Map;
import net.runelite.client.config.ConfigItem;
import org.junit.Assert;
import org.junit.Test;
import rs117.hd.HdPluginConfig;
import rs117.hd.config.SeasonalTheme;
import rs117.hd.scene.EnvironmentManager;
import rs117.hd.scene.ModelOverrideManager;
import rs117.hd.scene.environments.Environment;
import rs117.hd.scene.materials.Material;
import rs117.hd.scene.model_overrides.ModelOverride;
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
	public void testNeutralEnvironment() {
		var def = Environment.DEFAULT;
		var env = def.copy();
		env.fogDepth = 50;
		env.groundFogOpacity = .5f;
		env.directionalStrength = 3;
		env.ambientStrength = 5;
		env.underglowStrength = 2;

		EnvironmentManager.applyVanillaNeutral(env);

		Assert.assertEquals(0, env.fogDepth, 0);
		Assert.assertEquals(0, env.groundFogOpacity, 0);
		Assert.assertEquals(0, env.underglowStrength, 0);
		Assert.assertEquals(def.ambientStrength, env.ambientStrength, 0);
		Assert.assertEquals(def.directionalStrength, env.directionalStrength, 0);
		Assert.assertArrayEquals(def.getAmbientColor(), env.getAmbientColor(), 0f);
		Assert.assertArrayEquals(def.getDirectionalColor(), env.getDirectionalColor(), 0f);
	}

	@Test
	public void testEnvironmentPositionsUnique() throws NoSuchMethodException {
		var positions = new HashSet<Integer>();
		for (var method : HdPluginConfig.class.getDeclaredMethods()) {
			var item = method.getAnnotation(ConfigItem.class);
			if (item != null && item.section().equals(HdPluginConfig.environmentSettings))
				Assert.assertTrue("Duplicate position " + item.position() + " on " + method.getName(), positions.add(item.position()));
		}
		Assert.assertEquals(14, HdPluginConfig.class.getDeclaredMethod("vanillaStyle").getAnnotation(ConfigItem.class).position());
	}

	@Test
	public void testSeasonalTileOverrideNames() {
		Assert.assertTrue(TileOverride.isSeasonalName("WINTER_GRASS"));
		Assert.assertTrue(TileOverride.isSeasonalName("AUTUMN_GRASS"));
		Assert.assertFalse(TileOverride.isSeasonalName("GRASS_1"));
		Assert.assertFalse(TileOverride.isSeasonalName(null));
	}

	@Test
	public void testSeasonalFoliageOnly() {
		var autumnLeaves = new Material().seasonalFoliage(true);
		var override = new ModelOverride()
			.uvScale(.8f)
			.materialOverrides(Map.of(Material.NONE, new ModelOverride().textureMaterial(autumnLeaves)));

		var reduced = override.seasonalFoliageOnly();

		Assert.assertNotNull(reduced);
		Assert.assertEquals(1, reduced.uvScale, 0);
		Assert.assertSame(autumnLeaves, reduced.materialOverrides.get(Material.NONE).textureMaterial);
		// Nothing to keep without seasonal leaves
		Assert.assertNull(new ModelOverride().seasonalFoliageOnly());
		Assert.assertNull(new ModelOverride()
			.materialOverrides(Map.of(Material.NONE, new ModelOverride().textureMaterial(new Material())))
			.seasonalFoliageOnly());
	}
}
