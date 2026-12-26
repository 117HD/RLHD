/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
 * Copyright (c) 2021, 117 <https://twitter.com/117scape>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package rs117.hd;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;
import rs117.hd.config.AntiAliasingMode;
import rs117.hd.config.ColorBlindMode;
import rs117.hd.config.ColorFilter;
import rs117.hd.config.Contrast;
import rs117.hd.config.CpuUsageLimit;
import rs117.hd.config.DaylightCycle;
import rs117.hd.config.DefaultBoolean;
import rs117.hd.config.DefaultSkyColor;
import rs117.hd.config.DynamicLights;
import rs117.hd.config.FogDepthMode;
import rs117.hd.config.GroundBlending;
import rs117.hd.config.InfernalCape;
import rs117.hd.config.MoonBehavior;
import rs117.hd.config.MoonPhase;
import rs117.hd.config.Saturation;
import rs117.hd.config.SceneScalingMode;
import rs117.hd.config.SeasonalHemisphere;
import rs117.hd.config.SeasonalTheme;
import rs117.hd.config.ShadingMode;
import rs117.hd.config.ShadowDistance;
import rs117.hd.config.ShadowFiltering;
import rs117.hd.config.ShadowMode;
import rs117.hd.config.ShadowResolution;
import rs117.hd.config.StarMode;
import rs117.hd.config.TextureResolution;
import rs117.hd.config.UIScalingMode;
import rs117.hd.config.VanillaShadowMode;

import static rs117.hd.HdPlugin.MAX_DISTANCE;
import static rs117.hd.HdPlugin.MAX_FOG_DEPTH;
import static rs117.hd.HdPluginConfig.*;
import static rs117.hd.scene.SkyManager.DEFAULT_LATLON;
import static rs117.hd.utils.MathUtils.*;

@ConfigGroup(CONFIG_GROUP)
public interface HdPluginConfig extends Config
{
	String CONFIG_GROUP = "hd";

	/*====== General settings ======*/

	@ConfigSection(
		name = "General",
		description = "General settings",
		position = 0,
		closedByDefault = true
	)
	String generalSettings = "generalSettings";

	@Range(
		max = MAX_DISTANCE
	)
	@Units(" tiles")
	@ConfigItem(
		keyName = "drawDistance",
		name = "Draw distance",
		description =
			"The number of tiles to draw in either direction from the camera, up to a maximum of 184.<br>" +
			"Depending on where the scene is centered, you might only see 16 tiles in one direction, unless you extend map loading.",
		position = 1,
		section = generalSettings
	)
	default int drawDistance() {
		return 50;
	}

	@Range(
		min = 25,
		max = MAX_DISTANCE
	)
	@Units(" tiles")
	@ConfigItem(
		keyName = "detailDistance",
		name = "Detail distance",
		description =
			"The number of tiles to draw animated models in either direction from the camera, up to a maximum of 184.<br>" +
			"Reducing this can help with performance, particularly in crowded sailing areas.",
		position = 2,
		section = generalSettings
	)
	default int detailDrawDistance() {
		return 70;
	}

	String KEY_EXPANDED_MAP_LOADING_CHUNKS = "expandedMapLoadingChunks";
	@Range(
		max = 5
	)
	@Units(" chunks")
	@ConfigItem(
		keyName = KEY_EXPANDED_MAP_LOADING_CHUNKS,
		name = "Extended map loading",
		description =
			"How much further the map should be loaded. The maximum is 5 extra chunks.<br>" +
			"Note: extending the map can have a very high impact on performance.",
		position = 3,
		section = generalSettings
	)
	default int expandedMapLoadingChunks() {
		return 3;
	}

	String KEY_HIDE_UNRELATED_AREAS = "hideUnrelatedAreas";
	@ConfigItem(
		keyName = KEY_HIDE_UNRELATED_AREAS,
		name = "Hide unrelated areas",
		description = "Hide unrelated areas which you shouldn't see from your current position.",
		position = 4,
		section = generalSettings
	)
	default boolean hideUnrelatedAreas() {
		return true;
	}

	String KEY_ANTI_ALIASING_MODE = "antiAliasingMode";
	@ConfigItem(
		keyName = KEY_ANTI_ALIASING_MODE,
		name = "Anti-aliasing",
		description =
			"Improves pixelated edges at the cost of significantly higher GPU usage.<br>" +
			"MSAA x16 is very expensive, so x8 is recommended if anti-aliasing is desired.",
		position = 5,
		section = generalSettings
	)
	default AntiAliasingMode antiAliasingMode()
	{
		return AntiAliasingMode.MSAA_8;
	}

	String KEY_SCENE_RESOLUTION_SCALE = "sceneResolutionScale";
	@ConfigItem(
		keyName = KEY_SCENE_RESOLUTION_SCALE,
		name = "Game resolution",
		description =
			"Render the game at a different resolution and stretch it to fit the screen.<br>" +
			"Reducing this can improve performance, particularly on very high-resolution displays.",
		position = 6,
		section = generalSettings
	)
	@Units(Units.PERCENT)
	@Range(min = 1, max = 200)
	default int sceneResolutionScale() {
		return 100;
	}

	@ConfigItem(
		keyName = "sceneScalingMode",
		name = "Game scaling mode",
		description = "The sampling function to use when upscaling the above reduced game resolution.",
		position = 7,
		section = generalSettings
	)
	default SceneScalingMode sceneScalingMode()
	{
		return SceneScalingMode.LINEAR;
	}

	String KEY_UI_SCALING_MODE = "uiScalingMode";
	@ConfigItem(
		keyName = KEY_UI_SCALING_MODE,
		name = "UI scaling mode",
		description =
			"The sampling function to use when the Stretched Mode plugin is enabled.<br>" +
			"Affects how the UI looks with non-integer scaling.",
		position = 8,
		section = generalSettings
	)
	default UIScalingMode uiScalingMode() {
		return UIScalingMode.HYBRID;
	}

	String KEY_ANISOTROPIC_FILTERING_LEVEL = "anisotropicFilteringLevel";
	@Range(
		min = 0,
		max = 16
	)
	@Units("x")
	@ConfigItem(
		keyName = KEY_ANISOTROPIC_FILTERING_LEVEL,
		name = "Anisotropic filtering",
		description =
			"Configures whether mipmapping and anisotropic filtering should be used.<br>" +
			"At zero, mipmapping is disabled and textures look the most pixelated.<br>" +
			"At 1 through 16, mipmapping is enabled, and textures look more blurry and smoothed out.<br>" +
			"The higher you go beyond 1, the less blurry textures will look, to a certain extent.",
		position = 9,
		section = generalSettings
	)
	default int anisotropicFilteringLevel()
	{
		return 16;
	}

	String KEY_NORMAL_MAPPING = "normalMapping";
	@ConfigItem(
		keyName = KEY_NORMAL_MAPPING,
		name = "Normal mapping",
		description = "Affects how light interacts with certain materials. Barely impacts performance.",
		position = 10,
		section = generalSettings
	)
	default boolean normalMapping() {
		return true;
	}

	String KEY_PARALLAX_OCCLUSION_MAPPING = "parallaxOcclusionMappingToggle";
	@ConfigItem(
		keyName = KEY_PARALLAX_OCCLUSION_MAPPING,
		name = "Parallax occlusion mapping",
		description = "Adds more depth to some materials, at the cost of higher GPU usage.",
		position = 11,
		section = generalSettings
	)
	default boolean parallaxOcclusionMapping() {
		return true;
	}

	String KEY_UNLOCK_FPS = "unlockFps";
	@ConfigItem(
		keyName = KEY_UNLOCK_FPS,
		name = "Unlock FPS",
		description = "Removes the 50 FPS cap for some game content, such as camera movement and dynamic lighting.",
		position = 12,
		section = generalSettings
	)
	default boolean unlockFps()
	{
		return false;
	}

	enum SyncMode
	{
		OFF,
		ON,
		ADAPTIVE
	}

	String KEY_VSYNC_MODE = "vsyncMode";
	@ConfigItem(
		keyName = KEY_VSYNC_MODE,
		name = "VSync mode",
		description =
			"Controls whether the frame rate should be synchronized with your monitor's refresh rate.<br>" +
			"If set to 'off', the FPS target option will be used instead.<br>" +
			"If set to 'adaptive', FPS will be limited to your monitor's refresh rate, which saves power.<br>" +
			"If set to 'on', the game will attempt to match your monitor's refresh rate <b>exactly</b>,<br>" +
			"but if it can't keep up, FPS will be <u>halved until it catches up</u>. This option is rarely desired.<br>" +
			"Note: GPUs that don't support Adaptive VSync will silently fall back to 'on'.",
		position = 13,
		section = generalSettings
	)
	default SyncMode syncMode()
	{
		return SyncMode.ADAPTIVE;
	}

	String KEY_FPS_TARGET = "fpsTarget";
	@ConfigItem(
		keyName = KEY_FPS_TARGET,
		name = "FPS target",
		description =
			"Controls the maximum number of frames per second.<br>" +
			"This setting only applies if Unlock FPS is enabled and VSync mode is set to 'off'.",
		position = 14,
		section = generalSettings
	)
	@Range(
		min = 0,
		max = 999
	)
	default int fpsTarget()
	{
		return 60;
	}

	String KEY_COLOR_BLINDNESS = "colorBlindMode";
	@ConfigItem(
		keyName = KEY_COLOR_BLINDNESS,
		name = "Color blindness",
		description = "Adjust colors to make them more distinguishable for people with a certain type of color blindness.",
		position = 15,
		section = generalSettings
	)
	default ColorBlindMode colorBlindness()
	{
		return ColorBlindMode.NONE;
	}

	@ConfigItem(
		keyName = "colorBlindnessIntensity",
		name = "Blindness intensity",
		description = "Specifies how intense the color blindness adjustment should be.",
		position = 16,
		section = generalSettings
	)
	@Units(Units.PERCENT)
	@Range(max = 100)
	default int colorBlindnessIntensity()
	{
		return 100;
	}

	@ConfigItem(
		keyName = "fSaturation",
		name = "Saturation",
		description = "Controls the saturation of the final rendered image.<br>" +
			"Intended to be kept between 0% and 120%.",
		position = 17,
		section = generalSettings
	)
	@Units(Units.PERCENT)
	@Range(min = -500, max = 500)
	default int saturation()
	{
		return round(oldSaturationDropdown().getAmount() * 100);
	}
	@ConfigItem(keyName = "saturation", hidden = true, name = "", description = "")
	default Saturation oldSaturationDropdown()
	{
		return Saturation.DEFAULT;
	}

	@ConfigItem(
		keyName = "fContrast",
		name = "Contrast",
		description = "Controls the contrast of the final rendered image.<br>" +
			"Intended to be kept between 90% and 110%.",
		position = 18,
		section = generalSettings
	)
	@Units(Units.PERCENT)
	@Range(min = -500, max = 500)
	default int contrast()
	{
		return round(oldContrastDropdown().getAmount() * 100);
	}
	@ConfigItem(keyName = "contrast", hidden = true, name = "", description = "")
	default Contrast oldContrastDropdown()
	{
		return Contrast.DEFAULT;
	}

	String KEY_BRIGHTNESS = "screenBrightness";
	@Range(
		min = 25,
		max = 400
	)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = KEY_BRIGHTNESS,
		name = "Brightness",
		description =
			"Controls the brightness of the game, excluding the UI.<br>" +
			"Adjust until the circle on the left is barely visible.",
		position = 19,
		section = generalSettings
	)
	default int brightness() {
		return 100;
	}


	/*====== Shadow settings ======*/

	@ConfigSection(
		name = "Shadows",
		description = "Shadow settings",
		position = 1,
		closedByDefault = true
	)
	String shadowSettings = "shadowSettings";

	String KEY_SHADOW_MODE = "shadowMode";
	@ConfigItem(
		keyName = KEY_SHADOW_MODE,
		name = "Shadow mode",
		description =
			"Render fully dynamic shadows.<br>" +
			"'Off' completely disables shadows.<br>" +
			"'Fast' enables fast shadows without any texture detail.<br>" +
			"'Detailed' enables shadows with support for texture detail.",
		position = 1,
		section = shadowSettings
	)
	default ShadowMode shadowMode() {
		return ShadowMode.DETAILED;
	}

	String KEY_SHADOW_RESOLUTION = "shadowResolution";
	@ConfigItem(
		keyName = KEY_SHADOW_RESOLUTION,
		name = "Shadow quality",
		description =
			"The resolution of the shadow map.<br>" +
			"Higher resolutions result in higher quality shadows, at the cost of higher GPU usage.",
		position = 2,
		section = shadowSettings
	)
	default ShadowResolution shadowResolution() {
		return ShadowResolution.RES_8192;
	}

	String KEY_SHADOW_FILTERING = "shadowFiltering";
	@ConfigItem(
		keyName = KEY_SHADOW_FILTERING,
		name = "Shadow filtering",
		description =
			"Filtering technique used when smoothing the edges of shadows.<br>" +
			"'Smooth low' smooths the shadow pixels evenly (PCF 2x2).<br>" +
			"'Smooth high' smooths the shadow pixels evenly (PCF 3x3).<br>" +
			"'Dithered low' smooths out pixelation using dithering.<br>" +
			"'Dithered high' smooths out pixelation using dithering (PCF 2x2).<br>" +
			"'Pixelated' retains slightly pixelated shadow edges.<br>" +
			"'Soft shadows' produces realistically soft shadows, at the cost of performance.",
		position = 3,
		section = shadowSettings
	)
	default ShadowFiltering shadowFiltering() {
		return ShadowFiltering.SMOOTH_HIGH;
	}

	String KEY_SHADOW_TRANSPARENCY = "enableShadowTransparency";
	@ConfigItem(
		keyName = KEY_SHADOW_TRANSPARENCY,
		name = "Shadow transparency",
		description = "Enable partial support for taking model transparency into account.",
		position = 4,
		section = shadowSettings
	)
	default boolean shadowTransparency() {
		return true;
	}

	String KEY_ROOF_SHADOWS = "experimentalRoofShadows";
	@ConfigItem(
		keyName = KEY_ROOF_SHADOWS,
		name = "Roof shadows",
		description = "Always cast shadows from roofs, even when they are hidden.",
		position = 5,
		section = shadowSettings
	)
	default boolean roofShadows() {
		return true;
	}

	String KEY_TERRAIN_SHADOWS = "terrainShadows";
	@ConfigItem(
		keyName = KEY_TERRAIN_SHADOWS,
		name = "Terrain shadows",
		description = "Allow terrain to cast shadows. May cause visual artifacts on slopes.",
		position = 6,
		section = shadowSettings
	)
	default boolean terrainShadows() {
		return true;
	}

	String KEY_CONSERVATIVE_SHADOW_CULLING = "expandShadowDraw";
	@ConfigItem(
		keyName = KEY_CONSERVATIVE_SHADOW_CULLING,
		name = "Remove shadow pop-in",
		description =
			"Render a potentially much larger part of the scene, to avoid shadows popping in and out<br>" +
			"based on what the camera currently sees. May significantly impact performance.",
		position = 7,
		section = shadowSettings
	)
	default boolean conservativeShadowCulling() {
		return false;
	}

	String KEY_VANILLA_SHADOW_MODE = "vanillaShadowMode";
	@ConfigItem(
		keyName = KEY_VANILLA_SHADOW_MODE,
		name = "Vanilla shadows",
		description =
			"Choose whether shadows built into models by Jagex should be hidden. This does not affect clickboxes.<br>" +
			"'Show in PvM' will retain shadows for falling crystals during the Olm fight and other useful cases.<br>" +
			"'Prefer in PvM' will do the above and also disable 117 HD's dynamic shadows in such cases.",
		position = 8,
		section = shadowSettings
	)
	default VanillaShadowMode vanillaShadowMode() {
		return VanillaShadowMode.SHOW_IN_PVM;
	}


	/*====== Lighting settings ======*/

	@ConfigSection(
		name = "Lighting",
		description = "Lighting settings",
		position = 2,
		closedByDefault = true
	)
	String lightingSettings = "lightingSettings";

	String KEY_LIGHTS = "dynamicLights";
	@ConfigItem(
		keyName = KEY_LIGHTS,
		name = "Lights",
		description =
			"The maximum number of dynamic lights visible at once.<br>" +
			"Reducing this may improve performance.",
		position = 0,
		section = lightingSettings
	)
	default DynamicLights dynamicLights() {
		return DynamicLights.SOME;
	}

	String KEY_OBJECT_LIGHTS = "objectLights";
	@ConfigItem(
		keyName = KEY_OBJECT_LIGHTS,
		name = "Object lights",
		description = "Adds dynamic lights to objects, such as lamps and fires.",
		position = 1,
		section = lightingSettings
	)
	default boolean objectLights() {
		return true;
	}

	String KEY_NPC_LIGHTS = "npcLights";
	@ConfigItem(
		keyName = KEY_NPC_LIGHTS,
		name = "NPC lights",
		description = "Adds dynamic lights to some NPCs, excluding pets and followers.",
		position = 1,
		section = lightingSettings
	)
	default boolean npcLights() {
		return true;
	}

	String KEY_PET_LIGHTS = "petLights";
	@ConfigItem(
		keyName = KEY_PET_LIGHTS,
		name = "Pet lights",
		description = "Adds dynamic lights to pets and followers.",
		position = 2,
		section = lightingSettings
	)
	default boolean petLights() {
		return true;
	}

	String KEY_THRALL_LIGHTS = "thrallLights";
	@ConfigItem(
		keyName = KEY_THRALL_LIGHTS,
		name = "Thrall lights",
		description = "Adds dynamic lights to thralls.",
		position = 3,
		section = lightingSettings
	)
	default boolean thrallLights() {
		return true;
	}

	String KEY_SPOTANIM_LIGHTS = "spotanimLights";
	@ConfigItem(
		keyName = KEY_SPOTANIM_LIGHTS,
		name = "Animation lights",
		description = "Adds dynamic lights to spells and other graphical effects.",
		position = 4,
		section = lightingSettings
	)
	default boolean spotanimLights() {
		return true;
	}

	String KEY_NON_COMBAT_SPELL_LIGHTS = "nonCombatSpellLights";
	@ConfigItem(
		keyName = KEY_NON_COMBAT_SPELL_LIGHTS,
		name = "Non-combat spell lights",
		description = "Adds dynamic lights to non-combat spells, such as alchemy and superheat item.",
		position = 5,
		section = lightingSettings
	)
	default boolean nonCombatSpellLights() {
		return true;
	}

	String KEY_TELEPORT_LIGHTS = "teleportLights";
	@ConfigItem(
		keyName = KEY_TELEPORT_LIGHTS,
		name = "Teleport lights",
		description = "Adds dynamic lights to teleports, such as home teleports, spellbook teleports and teleport items.",
		position = 6,
		section = lightingSettings
	)
	default boolean teleportLights() {
		return true;
	}

	String KEY_PROJECTILE_LIGHTS = "projectileLights";
	@ConfigItem(
		keyName = KEY_PROJECTILE_LIGHTS,
		name = "Projectile lights",
		description = "Adds dynamic lights to some projectiles.",
		position = 7,
		section = lightingSettings
	)
	default boolean projectileLights() {
		return true;
	}

	String KEY_WATER_SPECULAR_REFLECTIONS = "waterSpecularReflection";
	@ConfigItem(
		keyName = KEY_WATER_SPECULAR_REFLECTIONS,
		name = "Water sun & moon reflections",
		description = "Enables sun and moon highlights on water, including the fake sun when day & night is disabled.",
		position = 8,
		section = lightingSettings
	)
	default boolean waterSpecularReflections() {
		return true;
	}

	@ConfigItem(
		keyName = "underwaterCaustics",
		name = "Underwater caustics",
		description = "Apply underwater lighting effects to imitate sunlight passing through waves on the surface.",
		position = 9,
		section = lightingSettings
	)
	default boolean underwaterCaustics() {
		return true;
	}


	/*====== Day & night settings ======*/

	@ConfigSection(
		name = "Day & night",
		description = "Daylight cycle settings",
		position = 3,
		closedByDefault = false
	)
	String daylightCycleSettings = "daylightCycleSettings";

	String KEY_DAYLIGHT_CYCLE = "daylightCycle";
	@ConfigItem(
		keyName = KEY_DAYLIGHT_CYCLE,
		name = "Cycle mode",
		description =
			"Controls the day & night cycle behavior.<br>" +
			"'Off' disables the day & night cycle entirely.<br>" +
			"'Default' shows everyone the same sky, with one complete day passing per hour.<br>" +
			"'Real-time' matches the Sun & Moon in the real world, for your configured latitude & longitude.<br>" +
			"'Custom' follows the sun and moon at the configured location, respecting the Custom cycle duration.<br>" +
			"'Dawn' shows the sky just before sunrise.<br>" +
			"'Sunrise' shows a constant sunrise.<br>" +
			"'Day' shows constant daytime.<br>" +
			"'Sunset' shows a constant sunset.<br>" +
			"'Dusk' shows the sky just after sunset.<br>" +
			"'Night' shows constant night-time.",
		position = 0,
		section = daylightCycleSettings
	)
	default DaylightCycle daylightCycle() {
		return DaylightCycle.DEFAULT;
	}

	String KEY_NIGHT_BRIGHTNESS = "nightBrightness";
	@Range(min = 0, max = 300)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = KEY_NIGHT_BRIGHTNESS,
		name = "Night brightness",
		description =
			"Simulates your eyes adapting to darkness by brightening night-time lighting.<br>" +
			"'0%' disables night brightness adaptation entirely.<br>" +
			"'100%' yields good visibility at night.<br>" +
			"Values above 100% amplify the adjustment further, if needed.",
		position = 1,
		section = daylightCycleSettings
	)
	default int nightBrightness() {
		return 100;
	}

	String KEY_STARS = "stars";
	@ConfigItem(
		keyName = KEY_STARS,
		name = "Stars",
		description =
			"'Off' hides stars.<br>" +
			"'Realistic' follows the sky's celestial rotation.<br>" +
			"'Artistic' rotates horizontally with slight parallax.<br>" +
			"'Static' keeps the realistic star field fixed in place.",
		position = 2,
		section = daylightCycleSettings
	)
	default StarMode starMode() {
		return StarMode.REALISTIC;
	}

	String KEY_NEBULAE = "nebulae";
	@ConfigItem(
		keyName = KEY_NEBULAE,
		name = "Nebulae",
		description = "Show clouds of cosmic dust and gas in the night sky.",
		position = 3,
		section = daylightCycleSettings
	)
	default boolean enableNebulae() {
		return true;
	}

	String KEY_MOON_BEHAVIOR = "moonBehavior";
	@ConfigItem(
		keyName = KEY_MOON_BEHAVIOR,
		name = "Moon behavior",
		description =
			"Controls how the moon moves across the sky.<br>" +
			"'Disabled' hides the moon, keeping half-moon illumination for scene lighting.<br>" +
			"'Realistic orbit' makes the moon orbit naturally, independent of the sun.<br>" +
			"'Mirror the sun' keeps the moon opposite the sun.<br>" +
			"'Static' keeps the moon at a fixed point in the sky.",
		position = 4,
		section = daylightCycleSettings
	)
	default MoonBehavior moonBehavior() {
		return MoonBehavior.REALISTIC;
	}

	String KEY_MOON_PHASE = "moonPhase";
	@ConfigItem(
		keyName = KEY_MOON_PHASE,
		name = "Moon phase",
		description =
			"Controls the portion of the moon which is lit by the sun.<br>" +
			"'Dynamic' lights up the moon based on its position relative to the sun.<br>" +
			"All other options lock the moon in a particular lunar phase.",
		position = 5,
		section = daylightCycleSettings
	)
	default MoonPhase moonPhase() {
		return MoonPhase.DYNAMIC;
	}

	String KEY_CUSTOM_CYCLE_DURATION = "customCycleDurationMinutes";
	@Range(min = 1)
	@Units(Units.MINUTES)
	@ConfigItem(
		keyName = KEY_CUSTOM_CYCLE_DURATION,
		name = "Custom cycle duration",
		description = "Configures how long each Custom day & night cycle lasts.",
		position = 6,
		section = daylightCycleSettings
	)
	default int customCycleDurationMinutes() {
		return 60;
	}

	String KEY_LATITUDE_DEGREES = "latitudeDegrees";
	@Range(min = -90, max = 90)
	@Units("°")
	@ConfigItem(
		keyName = KEY_LATITUDE_DEGREES,
		name = "Real-time latitude",
		description =
			"<b>Advanced setting</b>: Change the latitude coordinate for realistic sun and moon movement for a location on Earth.<br>" +
			"Only applies to Real-time and Custom cycle modes. Defaults to New York City.<br>" +
			"For southern latitudes, use negative values. For more precise timing, you can provide<br>" +
			"coordinates including decimals in the in-game chat with: <b>::117hd latlon &lt;latitude&gt; &lt;longitude&gt;</b><br>" +
			"To return to using the values specified in the config panel, type: <b>::117hd latlon reset</b>",
		position = 7,
		section = daylightCycleSettings
	)
	default int latitudeDegrees() {
		return round(DEFAULT_LATLON[0]);
	}

	String KEY_LONGITUDE_DEGREES = "longitudeDegrees";
	@Range(min = -180, max = 180)
	@Units("°")
	@ConfigItem(
		keyName = KEY_LONGITUDE_DEGREES,
		name = "Real-time longitude",
		description =
			"<b>Advanced setting</b>: Change the longitude coordinate for realistic sun and moon movement for a location on Earth.<br>" +
			"Only applies to Real-time and Custom cycle modes. Defaults to New York City.<br>" +
			"For western longitudes, use negative values. For more precise timing, you can provide<br>" +
			"coordinates including decimals in the in-game chat with: <b>::117hd latlon &lt;latitude&gt; &lt;longitude&gt;</b><br>" +
			"To return to using the values specified in the config panel, type: <b>::117hd latlon reset</b>",
		position = 8,
		section = daylightCycleSettings
	)
	default int longitudeDegrees() {
		return round(DEFAULT_LATLON[1]);
	}


	/*====== Environment settings ======*/

	@ConfigSection(
		name = "Environment",
		description = "Environment settings",
		position = 4,
		closedByDefault = true
	)
	String environmentSettings = "environmentSettings";

	String KEY_SEASONAL_THEME = "seasonalTheme";
	@ConfigItem(
		keyName = KEY_SEASONAL_THEME,
		name = "Seasonal theme",
		description = "Festive themes for Gielinor.",
		position = 0,
		section = environmentSettings
	)
	default SeasonalTheme seasonalTheme() {
		return SeasonalTheme.AUTOMATIC;
	}

	String KEY_SEASONAL_HEMISPHERE = "seasonalHemisphere";
	@ConfigItem(
		keyName = KEY_SEASONAL_HEMISPHERE,
		name = "Seasonal hemisphere",
		description = "Determines which hemisphere the 'Automatic' seasonal theme should consider.",
		position = 1,
		section = environmentSettings
	)
	default SeasonalHemisphere seasonalHemisphere() {
		return SeasonalHemisphere.NORTHERN;
	}

	String KEY_SEASONAL_FOLIAGE = "seasonalFoliage";
	@ConfigItem(
		keyName = KEY_SEASONAL_FOLIAGE,
		name = "Seasonal foliage",
		description = "Allow seasonal themes to change the color of tree leaves.",
		position = 2,
		section = environmentSettings
	)
	default boolean seasonalFoliage() {
		return true;
	}

	@ConfigItem(
		keyName = "fogDepthMode",
		name = "Fog depth mode",
		description =
			"Determines how the fog amount is controlled.<br>" +
			"'Dynamic' changes fog depth based on the area, while<br>" +
			"'Static' respects the manually defined fog depth.",
		position = 3,
		section = environmentSettings
	)
	default FogDepthMode fogDepthMode()
	{
		return FogDepthMode.DYNAMIC;
	}

	@Range(
		max = MAX_FOG_DEPTH
	)
	@Units(" tiles")
	@ConfigItem(
		keyName = "fogDepth",
		name = "Static fog depth",
		description =
			"Specify how far from the edge fog should reach.<br>" +
			"This applies only when 'Fog depth mode' is set to 'Static'.",
		position = 4,
		section = environmentSettings
	)
	default int fogDepth()
	{
		return 5;
	}

	@ConfigItem(
		keyName = "groundFog",
		name = "Ground fog",
		description = "Enables a height-based fog effect that covers the ground in certain areas.",
		position = 5,
		section = environmentSettings
	)
	default boolean groundFog() {
		return true;
	}

	@ConfigItem(
		keyName = "defaultSkyColor",
		name = "Default sky",
		description =
			"Specify a sky color to use when the current area doesn't have a sky color defined.<br>" +
			"This only applies when the default summer seasonal theme is active.<br>" +
			"If set to 'RuneLite Skybox', the sky color from RuneLite's Skybox plugin will be used.<br>" +
			"If set to 'Old School Black', the sky will be black and water will remain blue, but for any<br>" +
			"other option, the water color will be influenced by the sky color.",
		position = 6,
		section = environmentSettings
	)
	default DefaultSkyColor defaultSkyColor()
	{
		return DefaultSkyColor.DEFAULT;
	}

	@ConfigItem(
		keyName = "overrideSky",
		name = "Override sky color",
		description = "Forces the default sky color to be used in all environments.",
		position = 7,
		section = environmentSettings
	)
	default boolean overrideSky() {
		return false;
	}

	String KEY_MODEL_TEXTURES = "objectTextures";
	@ConfigItem(
		keyName = KEY_MODEL_TEXTURES,
		name = "Model textures",
		description = "Adds new textures to most models. If disabled, the standard game textures will be used instead.",
		position = 8,
		section = environmentSettings
	)
	default boolean modelTextures() {
		return true;
	}

	String KEY_GROUND_TEXTURES = "groundTextures";
	@ConfigItem(
		keyName = KEY_GROUND_TEXTURES,
		name = "Ground textures",
		description = "Adds new textures to most ground tiles.",
		position = 9,
		section = environmentSettings
	)
	default boolean groundTextures()
	{
		return true;
	}

	String KEY_TEXTURE_RESOLUTION = "textureResolution";
	@ConfigItem(
		keyName = KEY_TEXTURE_RESOLUTION,
		name = "Texture resolution",
		description = "Controls the resolution used for all in-game textures.",
		position = 10,
		section = environmentSettings
	)
	default TextureResolution textureResolution()
	{
		return TextureResolution.RES_256;
	}

	String KEY_GROUND_BLENDING = "groundBlendingv2";
	@ConfigItem(
		keyName = KEY_GROUND_BLENDING,
		name = "Ground blending",
		description =
			"Controls whether ground tiles should blend into each other, or have distinct edges.<br>" +
			"When set to 'Textures only', textures may blend between tiles, but not their colors.",
		position = 11,
		section = environmentSettings
	)
	default GroundBlending groundBlending()
	{
		return groundBlendingv1() ? GroundBlending.ON : GroundBlending.TEXTURES_ONLY;
	}
	@ConfigItem(keyName = "groundBlending", hidden = true, name = "", description = "")
	default boolean groundBlendingv1() {
		return true;
	}

	String KEY_WIND_DISPLACEMENT = "windDisplacement";
	@ConfigItem(
		keyName = KEY_WIND_DISPLACEMENT,
		name = "Wind displacement",
		description = "Controls whether things like grass and leaves should be affected by wind.",
		position = 12,
		section = environmentSettings
	)
	default boolean windDisplacement() {
		return true;
	}

	String KEY_CHARACTER_DISPLACEMENT = "characterDisplacement";
	@ConfigItem(
		keyName = KEY_CHARACTER_DISPLACEMENT,
		name = "Character displacement",
		description = "Let players & NPCs affect things like grass whilst walking around.",
		position = 13,
		section = environmentSettings
	)
	default boolean characterDisplacement() {
		return true;
	}

	String KEY_HIDE_VANILLA_WATER_EFFECTS = "hideVanillaWaterEffects";
	@ConfigItem(
		keyName = KEY_HIDE_VANILLA_WATER_EFFECTS,
		name = "Hide vanilla water ripples",
		description = "Hide vanilla ripples found around objects floating in the water.",
		position = 16,
		section = environmentSettings
	)
	default boolean hideVanillaWaterEffects() { return true; }

	String KEY_POH_THEME_ENVIRONMENTS = "pohThemeEnvironments";
	@ConfigItem(
		keyName = KEY_POH_THEME_ENVIRONMENTS,
		name = "Player-owned house themes",
		description = "Change the environmental lighting based on the POH style.",
		position = 17,
		section = environmentSettings
	)
	default boolean pohThemeEnvironments() { return true; }

	String KEY_RECOLOR_GROUND_OBJECTS = "recolorGroundObjects";
	@ConfigItem(
		keyName = KEY_RECOLOR_GROUND_OBJECTS,
		name = "Color-matched ground objects",
		description = "Recolors grass and other small ground objects to match the tile's color.",
		position = 18,
		section = environmentSettings
	)
	default boolean recolorGroundObjects() { return true; }


	/*====== Miscellaneous settings ======*/

	@ConfigSection(
		name = "Miscellaneous",
		description = "Miscellaneous settings",
		position = 5,
		closedByDefault = true
	)
	String miscellaneousSettings = "miscellaneousSettings";

	String KEY_CPU_USAGE_LIMIT = "cpuUsageLimit";
	@ConfigItem(
		keyName = KEY_CPU_USAGE_LIMIT,
		name = "CPU usage",
		description =
			"Specify how much of your processor the plugin should be allowed to use.<br>" +
			"If you play with multiple clients or use other heavy programs on the side,<br>" +
			"reducing this may improve their performance.<br>" +
			"Defaults to Max, allowing the processor to be fully utilized.",
		section = miscellaneousSettings,
		position = -100
	)
	default CpuUsageLimit cpuUsageLimit() {
		return CpuUsageLimit.MAX;
	}

	String KEY_POWER_SAVING = "powerSaving";
	@ConfigItem(
		keyName = KEY_POWER_SAVING,
		name = "Reduce CPU when unfocused",
		description = "Automatically reduce CPU load when the game has not been in focus for 15 seconds.",
		section = miscellaneousSettings,
		position = -99
	)
	default boolean powerSaving() {
		return false;
	}

	String KEY_INFERNAL_CAPE = "infernalCape";
	@ConfigItem(
		keyName = KEY_INFERNAL_CAPE,
		name = "Infernal cape",
		description =
			"Replace the infernal cape texture with a more detailed version.<br>" +
			"Note: with Anisotropic filtering above zero, the cape may look blurry when zoomed out.",
		section = miscellaneousSettings
	)
	default InfernalCape infernalCape() {
		return InfernalCape.HD;
	}

	String KEY_VANILLA_COLOR_BANDING = "vanillaColorBanding";
	@ConfigItem(
		keyName = KEY_VANILLA_COLOR_BANDING,
		name = "Vanilla color banding",
		description =
			"Blend between colors similarly to how it works in vanilla, with clearly defined bands of color.<br>" +
			"This isn't really noticeable on textured surfaces, and is intended to be used without ground textures.",
		section = miscellaneousSettings
	)
	default boolean vanillaColorBanding() {
		return false;
	}

	String KEY_LOW_MEMORY_MODE = "lowMemoryMode";
	@ConfigItem(
		keyName = KEY_LOW_MEMORY_MODE,
		name = "Low memory mode",
		description = "Turns off features which require extra memory, such as model caching, faster scene loading & extended scene loading.",
		warning =
			"<html>This <b>will not</b> result in better performance. It is recommended only if you are unable to install<br>" +
			"the 64-bit version of RuneLite, or if your computer has a very low amount of memory available.</html>",
		section = miscellaneousSettings
	)
	default boolean lowMemoryMode() {
		return false;
	}

	String KEY_COLOR_FILTER = "colorFilter";
	@ConfigItem(
		keyName = KEY_COLOR_FILTER,
		name = "Color filter",
		description = "Apply a color filter to the game as a post-processing effect.",
		section = miscellaneousSettings
	)
	default ColorFilter colorFilter() {
		return ColorFilter.NONE;
	}

	String KEY_REMOVE_VERTEX_SNAPPING = "removeVertexSnapping";
	@ConfigItem(
		keyName = KEY_REMOVE_VERTEX_SNAPPING,
		name = "Remove vertex snapping",
		description =
			"Removes vertex snapping from most animations.<br>" +
			"Most animations are barely affected by this, and it only has an effect if the animation smoothing plugin is turned off.<br>" +
			"To see quite clearly what impact this option has, a good example is the godsword idle animation.",
		section = miscellaneousSettings
	)
	default boolean removeVertexSnapping() {
		return true;
	}

	String KEY_FILL_GAPS_IN_TERRAIN = "fillGapsInTerrain";
	@ConfigItem(
		keyName = KEY_FILL_GAPS_IN_TERRAIN,
		name = "Fill gaps in terrain",
		description = "Attempt to patch all holes in the ground, such as around trapdoors and ladders.",
		section = miscellaneousSettings
	)
	default boolean fillGapsInTerrain() {
		return true;
	}

	String KEY_FLAT_SHADING = "flatShading";
	@ConfigItem(
		keyName = KEY_FLAT_SHADING,
		name = "Flat shading",
		description = "Gives a more low-poly look to the game.",
		section = miscellaneousSettings
	)
	default boolean flatShading() {
		return false;
	}

	String KEY_GLARE_INTENSITY = "glareIntensity";
	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = KEY_GLARE_INTENSITY,
		name = "Glare intensity",
		description = "Reduce the glow around the sun & moon and their bright water reflections.",
		section = miscellaneousSettings
	)
	default int glareIntensity() {
		return 100;
	}

	String KEY_ZONE_STREAMING = "experimentalZoneStreaming";
	@ConfigItem(
		keyName = KEY_ZONE_STREAMING,
		name = "Zone streaming",
		description =
			"Load zones in parallel in the background, switching to new scenes almost instantly.<br>" +
			"You will see zones appear when they are loaded, instead of having to wait for them all at once.",
		section = miscellaneousSettings
	)
	default boolean zoneStreaming() {
		return true;
	}

	String KEY_WIREFRAME = "wireframe";
	@ConfigItem(
		keyName = KEY_WIREFRAME,
		name = "Wireframe",
		description = "Show the edges of individual triangles in the scene.",
		section = miscellaneousSettings
	)
	default boolean wireframe() {
		return false;
	}


	/*====== Legacy settings ======*/

	@ConfigSection(
		name = "Legacy",
		description = "Legacy options. If you dislike a change, you might find an option to change it back here.",
		position = 6,
		closedByDefault = true
	)
	String legacySettings = "legacySettings";

	String KEY_LEGACY_RENDERER = "legacyRenderer2";
	@ConfigItem(
		keyName = KEY_LEGACY_RENDERER,
		name = "Use legacy renderer",
		description = "The new renderer is required for sailing content, and generally performs better than the legacy renderer.",
		section = legacySettings,
		position = -100
	)
	default boolean legacyRenderer() {
		return false;
	}

	@ConfigItem(
		keyName = "useLegacyBrightness",
		name = "Use legacy brightness",
		description =
			"Whether the legacy brightness option below should be applied.<br>" +
			"We recommend leaving this disabled.",
		section = legacySettings,
		position = -99
	)
	default boolean useLegacyBrightness() {
		return false;
	}

	@Range(
		min = 1,
		max = 50
	)
	@ConfigItem(
		keyName = "brightness2",
		name = "Legacy brightness",
		description =
			"Controls the strength of the sun and ambient lighting.<br>" +
			"A brightness value of 20 is the default.",
		section = legacySettings,
		position = -98
	)
	default int legacyBrightness() {
		return 20;
	}

	@ConfigItem(
		keyName = "shadowDistance",
		name = "Legacy shadow distance",
		description =
			"The maximum draw distance for shadows.<br>" +
			"Shorter distances result in higher quality shadows.",
		position = -97,
		section = legacySettings
	)
	@Units(" tiles")
	default ShadowDistance shadowDistance()
	{
		return ShadowDistance.DISTANCE_50;
	}

	String KEY_MODEL_BATCHING = "useModelBatching";
	@ConfigItem(
		keyName = KEY_MODEL_BATCHING,
		name = "Legacy model batching",
		description =
			"With the legacy renderer, model batching improves performance by reusing identical models within the same frame.<br>" +
			"May cause instability and graphical bugs, particularly if Jagex makes engine changes.",
		position = -95,
		section = legacySettings
	)
	default boolean modelBatching() { return true; }

	String KEY_MODEL_CACHING = "useModelCaching";
	@ConfigItem(
		keyName = KEY_MODEL_CACHING,
		name = "Legacy model caching",
		description =
			"With the legacy renderer, model caching improves performance by saving and reusing model data from previous frames.<br>" +
			"May cause instability or graphical bugs, particularly if Jagex makes engine changes.",
		position = -94,
		section = legacySettings
	)
	default boolean modelCaching() { return true; }

	String KEY_MODEL_CACHE_SIZE = "modelCacheSizeMiBv2";
	@Range(
		min = 64,
		max = 16384
	)
	@Units(" MiB")
	@ConfigItem(
		keyName = KEY_MODEL_CACHE_SIZE,
		name = "Legacy cache size",
		description =
			"Size of the model cache in mebibytes (slightly more than megabytes).<br>" +
			"Generally, 512 MiB is plenty, with diminishing returns the higher you go.<br>" +
			"Minimum=64 MiB, maximum=16384 MiB",
		position = -93,
		section = legacySettings
	)
	default int modelCacheSizeMiB() {
		return modelCacheSizeMiBv1() / 4;
	}
	@ConfigItem(keyName = "modelCacheSizeMiB", hidden = true, name = "", description = "")
	default int modelCacheSizeMiBv1() {
		return 2048;
	}

	String KEY_LEGACY_GREY_COLORS = "reduceOverExposure";
	@ConfigItem(
		keyName = KEY_LEGACY_GREY_COLORS,
		name = "Legacy gray colors",
		description =
			"Previously, HD attempted to reduce overexposure by capping the maximum color brightness,<br>" +
			"which changed white colors into dull shades of gray. This option brings back that old behavior.",
		section = legacySettings
	)
	default boolean legacyGreyColors() {
		return false;
	}

	String KEY_LEGACY_TOB_ENVIRONMENT = "legacyTobEnvironment";
	@ConfigItem(
		keyName = KEY_LEGACY_TOB_ENVIRONMENT,
		name = "Legacy Theatre of Blood",
		description =
			"Previously, Theatre of Blood used to look a whole lot more blue, which<br>" +
			"some people grew really used to. This option brings back that same old look.",
		section = legacySettings
	)
	default boolean legacyTobEnvironment() {
		return false;
	}

	String KEY_LEGACY_TZHAAR_RESKIN = "tzhaarHD";
	@ConfigItem(
		keyName = KEY_LEGACY_TZHAAR_RESKIN,
		name = "Legacy TzHaar city reskin",
		description = "Recolors the TzHaar city of Mor Ul Rek to give it an appearance similar to that of its 2008 HD variant.",
		section = legacySettings
	)
	default boolean legacyTzHaarReskin() {
		return false;
	}

	String KEY_LEGACY_BOAT_SILHOUETTES = "legacyBoatSilhouettes";
	@ConfigItem(
		keyName = KEY_LEGACY_BOAT_SILHOUETTES,
		name = "Legacy boat silhouettes",
		description = "Renders boat silhouettes with textures like before.",
		section = legacySettings
	)
	default boolean legacyBoatSilhouettes() {
		return false;
	}

	String KEY_LEGACY_DISABLE_ENVIRONMENTAL_LIGHTING = "legacyDisableEnvironmentalLighting";
	@ConfigItem(
		keyName = KEY_LEGACY_DISABLE_ENVIRONMENTAL_LIGHTING,
		name = "Disable environmental lighting",
		description = "Disable lighting tuned per environment, falling back to bright sunlight everywhere.",
		section = legacySettings
	)
	default boolean disableEnvironmentalLighting() {
		return false;
	}

	@ConfigItem(
		keyName = "legacyLightning",
		name = "Legacy lightning",
		description = "Crudely simulates lightning in areas such as Barrows and deep Wilderness.",
		section = legacySettings
	)
	default boolean legacyLightning() {
		return false;
	}


	/*====== Experimental settings ======*/

	@ConfigSection(
		name = "Experimental",
		description = "Experimental features. If you're experiencing issues, you should consider disabling these.",
		position = 7,
		closedByDefault = true
	)
	String experimentalSettings = "experimentalSettings";


	String KEY_PRESERVE_VANILLA_NORMALS = "experimentalPreserveVanillaNormals";
	@ConfigItem(
		keyName = KEY_PRESERVE_VANILLA_NORMALS,
		name = "Preserve vanilla normals",
		description = "Originally, 117 HD would respect vanilla normals, but these are often less accurate.",
		section = experimentalSettings
	)
	default boolean preserveVanillaNormals() {
		return false;
	}

	String KEY_SHADING_MODE = "experimentalShadingMode";
	@ConfigItem(
		keyName = KEY_SHADING_MODE,
		name = "Shading mode",
		description =
			"If you prefer playing without shadows, maybe you'll prefer vanilla shading or no shading as well.<br>" +
			"Keep in mind, with vanilla shading used alongside shadows, you can end up with double shading.",
		section = experimentalSettings
	)
	default ShadingMode shadingMode() {
		return ShadingMode.DEFAULT;
	}

	String KEY_DECOUPLE_WATER_FROM_SKY_COLOR = "experimentalDecoupleWaterFromSkyColor";
	@ConfigItem(
		keyName = KEY_DECOUPLE_WATER_FROM_SKY_COLOR,
		name = "Decouple water from sky color",
		description = "Some people prefer the water staying blue even with a different sky color active.",
		section = experimentalSettings
	)
	default boolean decoupleSkyAndWaterColor() {
		return false;
	}

	String KEY_SIMPLE_BOAT_SILHOUETTES = "experimentalSimpleBoatSilhouettes";
	@ConfigItem(
		keyName = KEY_SIMPLE_BOAT_SILHOUETTES,
		name = "Simple boat silhouettes",
		description = "Skip rendering animated objects when boats are flattened beneath other boats.",
		section = experimentalSettings
	)
	default boolean simpleBoatSilhouettes() {
		return true;
	}

	@ConfigItem(
		keyName = "experimentalNightAdaptationEverywhere",
		name = "Night adaptation everywhere",
		description = "Apply Day & night's 'Night brightness' adaptation to all dark scenes.",
		section = experimentalSettings
	)
	default boolean nightAdaptationEverywhere() {
		return false;
	}

	String KEY_DITHER_FADE_START = "experimentalDitherFadeStart";
	@Range(min = 0, max = 25)
	@ConfigItem(
		keyName = KEY_DITHER_FADE_START,
		name = "Dither fade start",
		description = "Distance from the near plane where dither fading starts.",
		section = experimentalSettings
	)
	default int ditherFadeStart() {
		return 0;
	}

	String KEY_DITHER_FADE_WIDTH = "experimentalDitherFadeWidth";
	@Range(min = 0, max = 25)
	@ConfigItem(
		keyName = KEY_DITHER_FADE_WIDTH,
		name = "Dither fade width",
		description = "Distance over which objects fade near the camera, Value of 0 will disable dither fading.",
		section = experimentalSettings
	)
	default int ditherFadeWidth() {
		return 15;
	}

	String KEY_DITHER_FADE_ROOFS = "experimentalDitherFadeRoofs";
	@ConfigItem(
		keyName = KEY_DITHER_FADE_ROOFS,
		name = "Dither fade roofs",
		description = "Fade roofs in and out instead of hiding them instantly. Requires dither fade to be enabled.",
		section = experimentalSettings
	)
	default boolean ditherFadeRoofs() {
		return false;
	}

	String KEY_DITHER_FADE_ROOF_DURATION = "experimentalDitherFadeRoofDuration";
	@Units(Units.MILLISECONDS)
	@ConfigItem(
		keyName = KEY_DITHER_FADE_ROOF_DURATION,
		name = "Roof fade duration",
		description = "How long it takes for roofs to fade in or out. Set to 0 to fade instantly.",
		section = experimentalSettings
	)
	default int ditherFadeRoofDuration() {
		return 250;
	}

	String KEY_DITHER_FADE_ROOF_DELAY = "experimentalDitherFadeRoofDelay";
	@Units(Units.MILLISECONDS)
	@ConfigItem(
		keyName = KEY_DITHER_FADE_ROOF_DELAY,
		name = "Roof fade delay",
		description = "How long it before roofs begin to fade in. Set to 0 to fade instantly.",
		section = experimentalSettings
	)
	default int ditherFadeRoofDelay() {
		return 500;
	}

	/*====== Technical settings ======*/

	@ConfigSection(
		name = "Technical",
		description = "Technical settings. Leave these on their default settings unless you know what you're doing.",
		position = 8,
		closedByDefault = true
	)
	String technicalSettings = "technicalSettings";

	String KEY_TILED_LIGHTING = "tiledLighting";
	@ConfigItem(
		keyName = KEY_TILED_LIGHTING,
		name = "Tiled lighting",
		description =
			"Allows rendering <b>a lot</b> more lights simultaneously.<br>" +
			"Disabled by default on older Intel GPUs.",
		section = technicalSettings
	)
	default DefaultBoolean tiledLighting() {
		return DefaultBoolean.DEFAULT;
	}
	@ConfigItem(keyName = KEY_TILED_LIGHTING, hidden = true, name = "", description = "")
	void tiledLighting(DefaultBoolean state);

	String KEY_IMAGE_LOAD_STORE = "experimentalTiledLightingImageStore";
	@ConfigItem(
		keyName = KEY_IMAGE_LOAD_STORE,
		name = "Image load store",
		description = "If you experience any issues with tiled lighting, disabling this <i>might</i> help.",
		section = technicalSettings
	)
	default DefaultBoolean imageLoadStore() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_INDIRECT_DRAW = "experimentalIndirectDraw";
	@ConfigItem(
		keyName = KEY_INDIRECT_DRAW,
		name = "Indirect draw",
		description =
			"Indirect draw is currently only enabled automatically for Nvidia GPUs.<br>" +
			"Enabling this <i>might</i> improve performance, if it is supported by your system.",
		section = technicalSettings
	)
	default DefaultBoolean indirectDraw() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_STORAGE_BUFFERS = "experimentalStorageBuffers";
	@ConfigItem(
		keyName = KEY_STORAGE_BUFFERS,
		name = "Storage buffers",
		description =
			"Storage buffers may improve performance, but may also cause graphical artifacts on some hardware.<br>" +
			"By default, we disable this automatically for Intel GPUs, since older ones can be problematic.",
		section = technicalSettings
	)
	default DefaultBoolean storageBuffers() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_POINT_SPRITES = "pointSprites";
	@ConfigItem(
		keyName = KEY_POINT_SPRITES,
		name = "Point sprites",
		description = "Controls whether GL_POINT_SPRITE should be used. The fallback uses instanced triangles.",
		section = technicalSettings
	)
	default DefaultBoolean pointSprites() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_ASYNC_MODEL_PROCESSING = "asyncModelProcessing";
	@ConfigItem(
		keyName = KEY_ASYNC_MODEL_PROCESSING,
		name = "Multithreaded model processing",
		description = "Process multiple models in parallel to improve performance for animated models.",
		section = technicalSettings
	)
	default boolean multithreadedModelProcessing() {
		return true;
	}

	String KEY_WINDOWS_HDR_CORRECTION = "windowsHdrCorrection";
	@ConfigItem(
		keyName = KEY_WINDOWS_HDR_CORRECTION,
		name = "Windows HDR correction",
		description =
			"Correctly simulates SDR gamma 2.2 when Windows is in HDR mode.<br>" +
			"Note: this does not enable HDR. It only works around an issue within Windows' HDR implementation.",
		section = technicalSettings
	)
	default boolean windowsHdrCorrection() {
		return false;
	}

	String KEY_MACOS_INTEL_WORKAROUND = "macosIntelWorkaround";
	@ConfigItem(
		keyName = KEY_MACOS_INTEL_WORKAROUND,
		name = "Intel-based Mac workaround",
		description = "Workaround for visual artifacts found on some Intel GPU drivers on macOS.",
		warning =
			"This setting can cause RuneLite to crash, and it can be difficult to undo.\n" +
			"Only enable it if you are seeing broken colors. Are you sure you want to enable this setting?",
		section = technicalSettings
	)
	default boolean macosIntelWorkaround() {
		return false;
	}

	String KEY_CENTROID_QUALIFIER = "centroidQualifier";
	@ConfigItem(
		keyName = KEY_CENTROID_QUALIFIER,
		name = "Centroid qualifier",
		description = "Prevents artifacts when MSAA is enabled.",
		section = technicalSettings
	)
	default DefaultBoolean centroidQualifier() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_FRAME_SYNCHRONIZATION = "frameSynchronization";
	@ConfigItem(
		keyName = KEY_FRAME_SYNCHRONIZATION,
		name = "Frame synchronization",
		description = "Waits for prior frames to complete rendering, to avoid corruption artifacts.",
		section = technicalSettings
	)
	default DefaultBoolean frameSynchronization() {
		return DefaultBoolean.DEFAULT;
	}

	String KEY_REPLACE_VANILLA_SKYBOXES = "replaceVanillaSkyboxes";
	@ConfigItem(
		keyName = KEY_REPLACE_VANILLA_SKYBOXES,
		name = "Replace vanilla skyboxes",
		description = "Replace the game's built-in skybox models with 117 HD's own implementation.",
		section = technicalSettings
	)
	default boolean replaceVanillaSkyboxes() {
		return true;
	}

	String KEY_VALIDATE_SHADERS = "validateShaders";
	@ConfigItem(
		keyName = KEY_VALIDATE_SHADERS,
		name = "Validate shaders",
		description = "Validate shaders after compilation. Useful for debugging.",
		section = technicalSettings
	)
	default DefaultBoolean validateShaders() {
		return DefaultBoolean.DEFAULT;
	}


	/*====== Internal settings ======*/

	@ConfigItem(keyName = "pluginUpdateMessage", hidden = true, name = "", description = "")
	void setPluginUpdateMessage(int version);
	@ConfigItem(keyName = "pluginUpdateMessage", hidden = true, name = "", description = "")
	default int getPluginUpdateMessage() {
		return 0;
	}

	String KEY_PRECISE_LATITUDE_LONGITUDE = "preciseLatitudeLongitude";
	@ConfigItem(keyName = KEY_PRECISE_LATITUDE_LONGITUDE, hidden = true, name = "", description = "")
	default String preciseLatLon() {
		return "";
	}
	@ConfigItem(keyName = KEY_PRECISE_LATITUDE_LONGITUDE, hidden = true, name = "", description = "")
	void setPreciseLatLon(String coordinates);
}
