package rs117.hd.tests;

import com.google.gson.Gson;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.*;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import org.junit.Assert;
import org.junit.Test;
import rs117.hd.HdPlugin;
import rs117.hd.HdPluginConfig;
import rs117.hd.config.ColorFilter;
import rs117.hd.config.DaylightCycle;
import rs117.hd.config.DefaultSkyColor;
import rs117.hd.config.DynamicLights;
import rs117.hd.config.FogDepthMode;
import rs117.hd.config.SeasonalTheme;
import rs117.hd.config.ShadingMode;
import rs117.hd.config.ShadowMode;
import rs117.hd.config.VanillaShadowMode;
import rs117.hd.opengl.shader.ShaderIncludes;
import rs117.hd.opengl.uniforms.UBOWaterTypes;
import rs117.hd.renderer.Renderer;
import rs117.hd.scene.EnvironmentManager;
import rs117.hd.scene.MaterialManager;
import rs117.hd.scene.ProceduralGenerator;
import rs117.hd.scene.SceneContext;
import rs117.hd.scene.SkyManager;
import rs117.hd.scene.WaterTypeManager;
import rs117.hd.scene.areas.AABB;
import rs117.hd.scene.areas.Area;
import rs117.hd.scene.environments.Environment;
import rs117.hd.scene.ground_materials.GroundMaterial;
import rs117.hd.scene.materials.Material;
import rs117.hd.scene.model_overrides.ModelOverride;
import rs117.hd.scene.tile_overrides.TileOverride;
import rs117.hd.scene.water_types.WaterType;
import rs117.hd.utils.ColorUtils;
import rs117.hd.utils.DeveloperTools;
import rs117.hd.utils.GsonUtils;
import rs117.hd.utils.HDVariables;
import rs117.hd.utils.ResourcePath;

import static org.mockito.Mockito.*;

public class VanillaPlusTest {
	/**
	 * Create a config which returns the default value of every item, unless overridden.
	 */
	private static HdPluginConfig mockConfig(boolean vanillaPlus, Object... overrides) {
		var values = new HashMap<String, Object>();
		values.put("vanillaPlus", vanillaPlus);
		for (int i = 0; i < overrides.length; i += 2)
			values.put((String) overrides[i], overrides[i + 1]);

		return (HdPluginConfig) Proxy.newProxyInstance(
			HdPluginConfig.class.getClassLoader(),
			new Class[] { HdPluginConfig.class },
			(proxy, method, args) -> {
				if (values.containsKey(method.getName()))
					return values.get(method.getName());
				if (!method.isDefault())
					throw new UnsupportedOperationException(method.getName());
				return MethodHandles
					.privateLookupIn(HdPluginConfig.class, MethodHandles.lookup())
					.unreflectSpecial(method, HdPluginConfig.class)
					.bindTo(proxy)
					.invokeWithArguments(args == null ? new Object[0] : args);
			}
		);
	}

	private static void inject(Object target, String fieldName, Object value) throws ReflectiveOperationException {
		Class<?> c = target.getClass();
		while (true) {
			try {
				Field field = c.getDeclaredField(fieldName);
				field.setAccessible(true);
				field.set(target, value);
				return;
			} catch (NoSuchFieldException ex) {
				c = c.getSuperclass();
				if (c == null)
					throw ex;
			}
		}
	}

	private static HdPlugin createPlugin(HdPluginConfig config) throws ReflectiveOperationException {
		var plugin = new HdPlugin();
		inject(plugin, "config", config);
		inject(plugin, "skyManager", mock(SkyManager.class));
		inject(plugin, "developerTools", mock(DeveloperTools.class));
		Method updateCachedConfigs = HdPlugin.class.getDeclaredMethod("updateCachedConfigs");
		updateCachedConfigs.setAccessible(true);
		updateCachedConfigs.invoke(plugin);
		return plugin;
	}

	@Test
	public void testConfigItem() throws NoSuchMethodException {
		var method = HdPluginConfig.class.getDeclaredMethod("vanillaPlus");
		var item = method.getAnnotation(ConfigItem.class);
		Assert.assertEquals(HdPluginConfig.KEY_VANILLA_PLUS, item.keyName());
		Assert.assertEquals("", item.section());
		Assert.assertFalse("Vanilla+ must be opt-in", mockConfig(false).vanillaPlus());

		// Top-level items are ordered alongside sections, so the position must be unique among both
		for (var other : HdPluginConfig.class.getDeclaredMethods()) {
			var otherItem = other.getAnnotation(ConfigItem.class);
			if (otherItem == null || other.equals(method) || !otherItem.section().isEmpty() || otherItem.hidden())
				continue;
			Assert.assertNotEquals("Position clashes with " + other.getName(), item.position(), otherItem.position());
		}
		for (var field : HdPluginConfig.class.getDeclaredFields()) {
			var section = field.getAnnotation(ConfigSection.class);
			if (section != null)
				Assert.assertNotEquals("Position clashes with " + field.getName(), item.position(), section.position());
		}
	}

	@Test
	public void testDefaultsUntouchedWhenDisabled() throws ReflectiveOperationException {
		var config = mockConfig(false);
		var plugin = createPlugin(config);
		Assert.assertFalse(plugin.configVanillaPlus);
		Assert.assertEquals(config.shadowMode(), plugin.configShadowMode);
		Assert.assertEquals(config.dynamicLights(), plugin.configDynamicLights);
		Assert.assertEquals(config.shadingMode(), plugin.configShadingMode);
		Assert.assertEquals(config.groundTextures(), plugin.configGroundTextures);
		Assert.assertEquals(config.modelTextures(), plugin.configModelTextures);
		Assert.assertEquals(config.groundBlending().colors, plugin.configGroundBlendingColors);
		Assert.assertEquals(config.defaultSkyColor(), plugin.configDefaultSkyColor);
		Assert.assertEquals(config.fogDepthMode(), plugin.configFogDepthMode);
		Assert.assertEquals(config.vanillaShadowMode(), plugin.configVanillaShadowMode);
	}

	@Test
	public void testForcedSettings() throws ReflectiveOperationException {
		var config = mockConfig(true, "colorFilter", ColorFilter.SEPIA, "seasonalTheme", SeasonalTheme.WINTER);
		var plugin = createPlugin(config);

		Assert.assertTrue(plugin.configVanillaPlus);
		// Shadows & lighting
		Assert.assertEquals(ShadowMode.OFF, plugin.configShadowMode);
		Assert.assertFalse(plugin.configShadowsEnabled);
		Assert.assertFalse(plugin.configTerrainShadows);
		Assert.assertEquals(VanillaShadowMode.SHOW, plugin.configVanillaShadowMode);
		Assert.assertFalse(plugin.configHideFakeShadows);
		Assert.assertEquals(DynamicLights.NONE, plugin.configDynamicLights);
		// Use the vanilla-lit colors as they are
		Assert.assertEquals(ShadingMode.VANILLA, plugin.configShadingMode);
		Assert.assertFalse(plugin.configUnlitFaceColors);
		Assert.assertFalse(plugin.configUndoVanillaShading);
		Assert.assertFalse(plugin.configLegacyGreyColors);
		Assert.assertEquals(ColorFilter.NONE, plugin.configColorFilter);
		// Textures & ground
		Assert.assertFalse(plugin.configGroundTextures);
		Assert.assertFalse(plugin.configModelTextures);
		Assert.assertFalse(plugin.configGroundBlending);
		Assert.assertFalse(plugin.configGroundBlendingColors);
		Assert.assertFalse(plugin.configGroundBlendingTextures);
		Assert.assertFalse(plugin.configWindDisplacement);
		Assert.assertFalse(plugin.configCharacterDisplacement);
		// Fog & sky
		Assert.assertEquals(FogDepthMode.NONE, plugin.configFogDepthMode);
		Assert.assertEquals(DefaultSkyColor.RUNELITE, plugin.configDefaultSkyColor);
		Assert.assertTrue(plugin.configOverrideSky);
		// Seasonal settings are kept
		Assert.assertEquals(SeasonalTheme.WINTER, plugin.configSeasonalTheme);
		Assert.assertEquals(config.seasonalFoliage(), plugin.configSeasonalFoliage);
	}

	@Test
	public void testStaticFogDepthIsKept() throws ReflectiveOperationException {
		var config = mockConfig(true, "fogDepthMode", FogDepthMode.USER_DEFINED);
		// Like the GPU plugin's fog depth option
		Assert.assertEquals(FogDepthMode.USER_DEFINED, createPlugin(config).configFogDepthMode);
	}

	private static String loadSceneFragmentShader(boolean vanillaPlus) throws Exception {
		var plugin = createPlugin(mockConfig(vanillaPlus));
		var waterTypeManager = mock(WaterTypeManager.class);
		waterTypeManager.uboWaterTypes = mock(UBOWaterTypes.class);
		inject(plugin, "waterTypeManager", waterTypeManager);
		inject(plugin, "materialManager", mock(MaterialManager.class));
		plugin.renderer = mock(Renderer.class);
		MaterialManager.MATERIALS = new Material[] { Material.NONE };

		ShaderIncludes includes = plugin.getShaderIncludes().copy()
			.define("WATER_PASS", false)
			.define("SHADER_TYPE", "FRAGMENT_SHADER");
		return includes.loadFile("scene_frag.glsl");
	}

	@Test
	public void testShaderDefines() throws Exception {
		// Defines only reach shaders which include them, so check the processed shader source
		var source = loadSceneFragmentShader(true);
		Assert.assertTrue(source.contains("#define VANILLA_PLUS 1"));
		Assert.assertTrue(source.contains("#define NORMAL_MAPPING 0"));
		Assert.assertTrue(source.contains("#define PARALLAX_OCCLUSION_MAPPING 0"));
		Assert.assertTrue(source.contains("#define UNDO_VANILLA_SHADING 0"));
		Assert.assertTrue(source.contains("#define SHADOW_MODE 0"));
		Assert.assertTrue(source.contains("#define DYNAMIC_LIGHTS 0"));
		Assert.assertTrue(source.contains("#define APPLY_COLOR_FILTER 0"));

		source = loadSceneFragmentShader(false);
		Assert.assertTrue(source.contains("#define VANILLA_PLUS 0"));
		Assert.assertTrue(source.contains("#define NORMAL_MAPPING 1"));
	}

	@Test
	public void testDaylightCycleDisabled() throws ReflectiveOperationException {
		for (boolean vanillaPlus : new boolean[] { false, true }) {
			var config = mockConfig(vanillaPlus);
			var skyManager = new SkyManager();
			inject(skyManager, "config", config);
			inject(skyManager, "plugin", createPlugin(config));
			skyManager.updateConfig();
			Assert.assertEquals(vanillaPlus || config.daylightCycle() == DaylightCycle.OFF, skyManager.isCycleDisabled());
		}
	}

	@Test
	public void testEnvironment() throws ReflectiveOperationException {
		var areaEnvironment = Environment.DEFAULT.copy();
		areaEnvironment.area = Area.ALL;

		for (boolean vanillaPlus : new boolean[] { false, true }) {
			int skyboxColor = 0x4080c0;
			var client = mock(Client.class);
			when(client.getSkyboxColor()).thenReturn(skyboxColor);

			var environmentManager = new EnvironmentManager();
			inject(environmentManager, "plugin", createPlugin(mockConfig(vanillaPlus)));
			inject(environmentManager, "client", client);
			inject(environmentManager, "environments", new Environment[] { areaEnvironment });

			var sceneContext = mock(SceneContext.class);
			inject(sceneContext, "environments", new ArrayList<Environment>());
			inject(sceneContext, "sceneBounds", new AABB(3200, 3200, 3300, 3300));
			environmentManager.loadSceneEnvironments(sceneContext);

			if (vanillaPlus) {
				// No per-area fog, lighting or atmosphere, and the sky matches the game's skybox color
				Assert.assertEquals(List.of(Environment.DEFAULT), sceneContext.environments);
				float[] expected = {
					ColorUtils.srgbToLinear((skyboxColor >> 16 & 0xFF) / 255f),
					ColorUtils.srgbToLinear((skyboxColor >> 8 & 0xFF) / 255f),
					ColorUtils.srgbToLinear((skyboxColor & 0xFF) / 255f)
				};
				Assert.assertArrayEquals(expected, environmentManager.getFogColor(Environment.DEFAULT), 1e-6f);
			} else {
				Assert.assertEquals(List.of(areaEnvironment, Environment.DEFAULT), sceneContext.environments);
			}
		}
	}

	private static final String TILE_OVERRIDES = "[" +
		"{ name: 'SEASONAL_GRASS', replacements: { WINTER_GRASS: 'season == SeasonalTheme.WINTER', DEFAULT_GRASS: true } }," +
		"{ name: 'WINTER_GRASS', maxHue: 0, maxSaturation: 0, shiftLightness: 40, maxLightness: 70, uvScale: 2, heightOffset: 5," +
		"  replacements: { WINTER_GRASS_NO_BLEND: '!blendingColors' } }," +
		"{ name: 'WINTER_GRASS_NO_BLEND', maxHue: 0, maxSaturation: 0, shiftLightness: 30 }," +
		"{ name: 'DEFAULT_GRASS', maxLightness: 55 }," +
		// The name doesn't make an override seasonal, only being reached through the seasonal theme does
		"{ name: 'WINTER_PLANKS', shiftLightness: 10, replacements: { WINTER_GRASS: 'season == SeasonalTheme.WINTER' } }," +
		"{ name: 'DARK_GRASS', replacements: { WINTER_GRASS: 'season == SeasonalTheme.WINTER && l < 20' } }" +
		"]";

	private static TileOverride[] loadTileOverrides(SeasonalTheme season) {
		var overrides = new Gson().fromJson(TILE_OVERRIDES, TileOverride[].class);
		var vars = (rs117.hd.utils.VariableSupplier) name -> {
			switch (name) {
				case HDVariables.VAR_SEASONAL_THEME:
					return season.ordinal();
				case HDVariables.VAR_GROUND_BLENDING_COLORS:
					return false;
			}
			if (name.startsWith("SeasonalTheme."))
				return SeasonalTheme.valueOf(name.substring(14)).ordinal();
			return null;
		};
		for (var override : overrides)
			override.normalize(overrides, vars);
		TileOverride.markSeasonalOverrides(overrides);
		return overrides;
	}

	private static TileOverride find(TileOverride[] overrides, String name) {
		return Arrays.stream(overrides).filter(o -> name.equals(o.name)).findFirst().orElseThrow();
	}

	@Test
	public void testSeasonalTileOverrides() {
		var winter = loadTileOverrides(SeasonalTheme.WINTER);
		var seasonal = Set.of("WINTER_GRASS", "WINTER_GRASS_NO_BLEND");
		for (var override : winter)
			Assert.assertEquals(override.name, seasonal.contains(override.name), override.seasonal);
		Assert.assertSame(find(winter, "WINTER_GRASS_NO_BLEND"), find(winter, "SEASONAL_GRASS").resolveReplacements(name -> null));
		Assert.assertFalse(TileOverride.NONE.seasonal);

		// Nothing is seasonal outside of seasonal themes, so Vanilla+ leaves every tile as it is in vanilla
		var summer = loadTileOverrides(SeasonalTheme.SUMMER);
		for (var override : summer)
			Assert.assertFalse(override.name, override.seasonal);
		Assert.assertSame(find(summer, "DEFAULT_GRASS"), find(summer, "SEASONAL_GRASS").resolveReplacements(name -> null));
	}

	@Test
	public void testTileOverrideColorAdjustmentsOnly() {
		var override = find(loadTileOverrides(SeasonalTheme.WINTER), "WINTER_GRASS");
		override.groundMaterial = new GroundMaterial("SNOW", Material.NONE);
		override.blended = false;
		override.uvOrientation = 512;

		int[] colors = { 0, 22 << 10 | 3 << 7 | 30, 40 << 10 | 7 << 7 | 100, 0xFFFF };
		int[] expected = Arrays.stream(colors).map(override::modifyColor).toArray();
		override.keepOnlyColorAdjustments();

		Assert.assertSame(GroundMaterial.NONE, override.groundMaterial);
		Assert.assertEquals(1, override.uvScale, 0);
		Assert.assertEquals(0, override.uvOrientation);
		Assert.assertEquals(0, override.heightOffset);
		Assert.assertTrue(override.blended);
		Assert.assertArrayEquals(expected, Arrays.stream(colors).map(override::modifyColor).toArray());
		// Snow: no hue or saturation, and brightened lightness
		Assert.assertEquals(70, override.modifyColor(22 << 10 | 3 << 7 | 30));
	}

	@Test
	public void testModelOverrideTexturesOnly() {
		var autumnLeaves = new Material().name("AUTUMN_LEAVES").seasonalFoliage(true);
		var seasonlessLeaves = new Material().name("SEASONLESS_LEAVES");
		var vanillaLeaves = new Material().name("LEAVES");
		var bark = new Material().name("BARK");
		var override = new ModelOverride()
			.description("Tree")
			.objectIds(Set.of(1276))
			.material(bark)
			.textureMaterial(seasonlessLeaves)
			.uvScale(.5f)
			.flatNormals(true)
			.hide(true)
			.materialOverrides(Map.of(
				vanillaLeaves, new ModelOverride().textureMaterial(autumnLeaves).flatNormals(true),
				bark, new ModelOverride().material(bark)
			));

		var reduced = override.vanillaPlusOverride();
		Assert.assertNotNull(reduced);
		Assert.assertEquals(Set.of(1276), reduced.objectIds);
		Assert.assertSame(Material.NONE, reduced.material);
		Assert.assertSame(seasonlessLeaves, reduced.textureMaterial);
		Assert.assertEquals(1, reduced.uvScale, 0);
		Assert.assertFalse(reduced.flatNormals);
		Assert.assertFalse(reduced.hide);
		Assert.assertEquals(Set.of(vanillaLeaves), reduced.materialOverrides.keySet());
		var leaves = reduced.materialOverrides.get(vanillaLeaves);
		Assert.assertSame(autumnLeaves, leaves.textureMaterial);
		Assert.assertFalse(leaves.flatNormals);

		// Overrides without textures have nothing left to keep, unless they affect detail culling
		Assert.assertNull(new ModelOverride().material(bark).hide(true).vanillaPlusOverride());
		Assert.assertNotNull(new ModelOverride().disableDetailCulling(true).vanillaPlusOverride());
	}

	@Test
	public void testVanillaBrightnessUniform() throws Exception {
		// The uniform block layout must match between Java and GLSL
		var glsl = new String(
			VanillaPlusTest.class.getResourceAsStream("/rs117/hd/uniforms/global.glsl").readAllBytes());
		Assert.assertTrue(glsl.matches("(?s).*float gammaCorrection;\\s*float vanillaBrightness;.*"));
		var fields = Arrays.stream(rs117.hd.opengl.uniforms.UBOGlobal.class.getDeclaredFields())
			.map(Field::getName).toArray(String[]::new);
		int gamma = Arrays.asList(fields).indexOf("gammaCorrection");
		Assert.assertEquals("vanillaBrightness", fields[gamma + 1]);
	}

	@Test
	public void testWaterKeepsVanillaColors() throws ReflectiveOperationException {
		var previousWater = WaterType.WATER;
		var previousSwampWater = WaterType.SWAMP_WATER_FLAT;
		WaterType.WATER = mock(WaterType.class);
		WaterType.SWAMP_WATER_FLAT = mock(WaterType.class);
		try {
			for (boolean vanillaPlus : new boolean[] { false, true }) {
				var waterTypeManager = mock(WaterTypeManager.class);
				when(waterTypeManager.getFallback(anyInt())).thenReturn(WaterType.WATER);
				var proceduralGenerator = new ProceduralGenerator();
				inject(proceduralGenerator, "plugin", createPlugin(mockConfig(vanillaPlus, "seasonalTheme", SeasonalTheme.WINTER)));
				inject(proceduralGenerator, "waterTypeManager", waterTypeManager);

				// Vanilla+ draws water with the game's textures, so seasonal tile colors, such as snow on the underlay
				// beneath water along a shore, must not shade it, just like they don't affect 117 HD's water
				for (int textureId : new int[] { 1, 24, 25, 150 })
					Assert.assertEquals("Texture " + textureId, vanillaPlus, proceduralGenerator.isVanillaPlusWater(textureId));
				for (int textureId : new int[] { -1, 0, 27, 44 })
					Assert.assertFalse("Texture " + textureId, proceduralGenerator.isVanillaPlusWater(textureId));

				Assert.assertSame(
					vanillaPlus ? WaterType.NONE : WaterType.WATER,
					proceduralGenerator.seasonalWaterType(TileOverride.NONE, 1));
			}
		} finally {
			WaterType.WATER = previousWater;
			WaterType.SWAMP_WATER_FLAT = previousSwampWater;
		}
	}

	private static Material[] loadMaterials(HdPlugin plugin) throws ReflectiveOperationException {
		inject(plugin, "gson", GsonUtils.wrap(new Gson()));
		var materialManager = new MaterialManager();
		inject(materialManager, "plugin", plugin);
		inject(materialManager, "vars", plugin.vars);
		Field path = MaterialManager.class.getDeclaredField("MATERIALS_PATH");
		path.setAccessible(true);
		Method load = MaterialManager.class.getDeclaredMethod("loadMaterials", ResourcePath.class);
		load.setAccessible(true);
		return (Material[]) load.invoke(materialManager, path.get(null));
	}

	private static Map<String, String> roofTextures(boolean vanillaPlus, boolean modelTextures, SeasonalTheme season)
		throws ReflectiveOperationException {
		var plugin = createPlugin(mockConfig(vanillaPlus, "seasonalTheme", season, "modelTextures", modelTextures));
		plugin.vars = new HDVariables();
		inject(plugin.vars, "plugin", plugin);
		var materials = loadMaterials(plugin);

		var textures = new HashMap<String, String>();
		for (var roof : ROOFS) {
			var original = Arrays.stream(materials).filter(m -> roof.equals(m.name)).findFirst().orElseThrow();
			var replacement = MaterialManager.resolveReplacement(original, materials, plugin.vars);
			textures.put(roof, replacement.resolveTextureOwner().name);
		}
		return textures;
	}

	private static final String[] ROOFS = {
		"ROOF_SHINGLES_RED",
		"ROOF_SHINGLES_GRAY",
		"ROOF_BRICK_TILE",
		"ROOF_BRICK_TILE_GREEN",
		"ROOF_BRICK_TILE_DARK",
		"ROOF_SLATE",
		"ROOF_WOODEN_SLATE"
	};

	@Test
	public void testWinterRoofs() throws ReflectiveOperationException {
		var snowyRoofs = Map.of(
			"ROOF_SHINGLES_RED", "WINTER_HD_ROOF_SHINGLES_RED",
			"ROOF_SHINGLES_GRAY", "WINTER_HD_ROOF_SHINGLES_GRAY",
			"ROOF_BRICK_TILE", "WINTER_HD_ROOF_BRICK_TILES",
			"ROOF_BRICK_TILE_GREEN", "WINTER_HD_ROOF_BRICK_TILES",
			"ROOF_BRICK_TILE_DARK", "WINTER_HD_ROOF_BRICK_TILES",
			"ROOF_SLATE", "WINTER_HD_ROOF_SLATE",
			"ROOF_WOODEN_SLATE", "WINTER_HD_ROOF_WOODEN_SLATE"
		);

		// Vanilla+ snows every roof that 117 HD does, using the same winter textures
		Assert.assertEquals(snowyRoofs, roofTextures(false, true, SeasonalTheme.WINTER));
		Assert.assertEquals(snowyRoofs, roofTextures(true, true, SeasonalTheme.WINTER));

		// Outside of winter, Vanilla+ keeps the vanilla roof textures
		var summer = roofTextures(true, true, SeasonalTheme.SUMMER);
		for (var roof : ROOFS)
			Assert.assertEquals(roof, summer.get(roof));

		// 117 HD without model textures is left as it was
		var withoutModelTextures = roofTextures(false, false, SeasonalTheme.WINTER);
		Assert.assertEquals("ROOF_SHINGLES_GRAY", withoutModelTextures.get("ROOF_SHINGLES_GRAY"));
		Assert.assertEquals("WINTER_HD_ROOF_SLATE", withoutModelTextures.get("ROOF_SLATE"));
	}
}
