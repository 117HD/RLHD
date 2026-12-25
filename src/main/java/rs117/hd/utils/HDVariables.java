package rs117.hd.utils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import javax.inject.Inject;
import javax.inject.Singleton;
import rs117.hd.HdPlugin;
import rs117.hd.HdPluginConfig;
import rs117.hd.config.InfernalCape;
import rs117.hd.config.SeasonalTheme;

@Singleton
public class HDVariables implements VariableSupplier {
	public static final String VAR_VANILLA_PLUS = "vanillaPlus";
	public static final String VAR_SEASONAL_THEME = "season";
	public static final String VAR_SEASONAL_FOLIAGE = "seasonalFoliage";
	public static final String VAR_MODEL_TEXTURES = "modelTextures";
	public static final String VAR_GROUND_TEXTURES = "groundTextures";
	public static final String VAR_GROUND_BLENDING_COLORS = "blendingColors";
	public static final String VAR_GROUND_BLENDING_TEXTURES = "blendingTextures";
	public static final String VAR_GROUND_BLENDING = "blending";
	public static final String VAR_GROUND_BLENDING_BOTH = "blendingBoth";
	public static final String VAR_GROUND_BLENDING_COLORS_ONLY = "blendingColorsOnly";
	public static final String VAR_GROUND_BLENDING_TEXTURES_ONLY = "blendingTexturesOnly";
	public static final String VAR_HD_INFERNAL_TEXTURE = "hdInfernalCape";
	public static final String VAR_LEGACY_INFERNAL_TEXTURE = "legacyInfernalCape";

	@Inject
	private HdPlugin plugin;

	@Inject
	private HdPluginConfig config;

	private static final List<Class<? extends Enum<? extends Enum<?>>>> VAR_ENUMS = List.of(
		SeasonalTheme.class
	);

	private LocalDateTime time = LocalDateTime.now();

	public void update() {
		time = LocalDateTime.now();
	}

	@Override
	public Object get(String name) {
		switch (name) {
			case VAR_VANILLA_PLUS:
				return plugin.configVanillaPlus;
			case VAR_SEASONAL_THEME:
				return plugin.configSeasonalTheme.ordinal();
			case VAR_SEASONAL_FOLIAGE:
				return plugin.configSeasonalFoliage;
			case VAR_MODEL_TEXTURES:
				return plugin.configModelTextures;
			case VAR_GROUND_TEXTURES:
				return plugin.configGroundTextures;
			case VAR_GROUND_BLENDING_COLORS:
				return plugin.configGroundBlendingColors;
			case VAR_GROUND_BLENDING_TEXTURES:
				return plugin.configGroundBlendingTextures;
			case VAR_GROUND_BLENDING:
				return plugin.configGroundBlendingColors || plugin.configGroundBlendingTextures;
			case VAR_GROUND_BLENDING_BOTH:
				return plugin.configGroundBlendingColors && plugin.configGroundBlendingTextures;
			case VAR_GROUND_BLENDING_COLORS_ONLY:
				return plugin.configGroundBlendingColors && !plugin.configGroundBlendingTextures;
			case VAR_GROUND_BLENDING_TEXTURES_ONLY:
				return !plugin.configGroundBlendingColors && plugin.configGroundBlendingTextures;
			case VAR_HD_INFERNAL_TEXTURE:
				return config.infernalCape() == InfernalCape.HD;
			case VAR_LEGACY_INFERNAL_TEXTURE:
				return config.infernalCape() == InfernalCape.LEGACY;
		}

		int i = name.indexOf('.');
		if (i > 0 && i < name.length() - 1) {
			var enumName = name.substring(0, i);
			for (var varEnum : VAR_ENUMS) {
				if (!enumName.equals(varEnum.getSimpleName()))
					continue;

				var enumKey = name.substring(i + 1);
				var enumConstants = varEnum.getEnumConstants();
				for (var enumConstant : enumConstants)
					if (enumKey.equals(enumConstant.name()))
						return enumConstant.ordinal();

				break;
			}
		}

		switch (name.toUpperCase(Locale.ROOT)) {
			case "TIME": return time.getHour() * 100 + time.getMinute();
			case "YEAR": return time.getYear();
			case "MONTH": return time.getMonthValue();
			case "DAY": return time.getDayOfMonth();
			case "DAY_OF_YEAR": return time.getDayOfYear();
			case "DAY_OF_WEEK": return time.getDayOfWeek().getValue();
			default: return null;
		}
	}
}
