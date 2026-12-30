package rs117.hd.scene.model_overrides;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import rs117.hd.HdPlugin;
import rs117.hd.config.SeasonalTheme;
import rs117.hd.config.VanillaShadowMode;
import rs117.hd.scene.GamevalManager;
import rs117.hd.scene.areas.AABB;
import rs117.hd.scene.materials.Material;
import rs117.hd.utils.ExpressionParser;
import rs117.hd.utils.ExpressionPredicate;
import rs117.hd.utils.Props;

import static net.runelite.api.Perspective.*;
import static rs117.hd.utils.ExpressionParser.asExpression;
import static rs117.hd.utils.ExpressionParser.parseExpression;
import static rs117.hd.utils.MathUtils.*;

@Slf4j
@Setter
@Accessors(fluent = true)
@NoArgsConstructor
@AllArgsConstructor
public class ModelOverride
{
	public static final ModelOverride NONE = new ModelOverride(true);
	public static final ModelOverride UNLIT = new ModelOverride(true)
		.material(Material.UNLIT)
		.undoVanillaShading(false);

	private static final Set<Integer> EMPTY = new HashSet<>();

	public String description = "UNKNOWN";

	// When, where or what the override should apply to
	@JsonAdapter(ExpressionParser.PredicateAdapter.class)
	public ExpressionPredicate condition = ExpressionPredicate.TRUE;
	public SeasonalTheme seasonalTheme;
	@JsonAdapter(AABB.ArrayAdapter.class)
	public AABB[] areas = {};
	@JsonAdapter(GamevalManager.NpcAdapter.class)
	public Set<Integer> npcIds = EMPTY;
	@JsonAdapter(GamevalManager.ObjectAdapter.class)
	public Set<Integer> objectIds = EMPTY;
	@JsonAdapter(GamevalManager.SpotanimAdapter.class)
	public Set<Integer> projectileIds = EMPTY;
	@JsonAdapter(GamevalManager.SpotanimAdapter.class)
	public Set<Integer> graphicsObjectIds = EMPTY;

	@SerializedName(value = "material", alternate = "baseMaterial")
	public Material material = Material.NONE;
	public Material textureMaterial = Material.NONE;
	public UvType uvType = UvType.VANILLA;
	public float uvScale = 1;
	public int uvOrientation = 0;
	public int uvOrientationX = 0;
	public int uvOrientationY = 0;
	public int uvOrientationZ = 0;
	public int rotate = 0;
	public boolean hide = false;
	public boolean disableDetailCulling = false;
	public boolean retainVanillaUvs = true;
	public boolean forceMaterialChanges = false;
	public boolean flatNormals = false;
	public boolean upwardsNormals = false;
	public boolean hideVanillaShadows = false;
	public boolean retainVanillaShadowsInPvm = false;
	public boolean hideHdShadowsInPvm = false;
	public boolean castShadows = true;
	public boolean receiveShadows = true;
	public boolean terrainVertexSnap = false;
	public boolean doubleSidedFaces = false;
	public boolean undoVanillaShading = true;
	private boolean hideAsWaterEffect = false;
	public float terrainVertexSnapThreshold = 0.125f;
	public float shadowOpacityThreshold = 0;
	public boolean shadowNormalBias = false;
	public TzHaarRecolorType tzHaarRecolorType = TzHaarRecolorType.NONE;
	public InheritTileColorType inheritTileColorType = InheritTileColorType.NONE;
	public WindDisplacement windDisplacementMode = WindDisplacement.DISABLED;
	public int windDisplacementModifier = 0;
	public boolean invertDisplacementStrength = false;
	public int depthBias = -1;
	public boolean disablePrioritySorting = false;
	public int heightOffset = 0;

	public String model;
	public float[] uvs;
	private ModelOverride[] materials;
	private JsonArray faces;

	private int setHue = -1;
	private int shiftHue;
	private int minHue;
	private int maxHue = 63;
	private int setSaturation = -1;
	private int shiftSaturation;
	private int minSaturation;
	private int maxSaturation = 7;
	private int setLightness = -1;
	private int shiftLightness;
	private int minLightness;
	private int maxLightness = 127;
	private int setAlpha = -1;
	private int shiftAlpha;
	private int minAlpha;
	private int maxAlpha = 255;

	@JsonAdapter(AABB.ArrayAdapter.class)
	public AABB[] hideInAreas = {};

	public Map<Material, ModelOverride> materialOverrides;
	public ModelOverride[] colorOverrides;

	private JsonElement colors;

	public transient boolean isDummy;
	public transient boolean isGenerated;
	public transient ModelOverride[] faceOverrides;
	public transient ModelOverride[] areaOverrides;
	public transient AABB[] areaOverrideBounds;
	public transient AhslPredicate ahslCondition;
	public transient boolean mightHaveTransparency;
	public transient boolean mightBeDoubleSided;
	public transient boolean modifiesVanillaTexture;
	public transient boolean modifiesColor;
	public transient boolean modifiesAlpha;

	// Transient not volatile, since access order can be random as it'll mean we'll just fall back to the full lookup
	private transient long cachedColorOverrideAhsl = -1;

	@FunctionalInterface
	public interface AhslPredicate {
		boolean test(int ahsl);
	}

	public void normalize(HdPlugin plugin) {
		if (condition == null)
			condition = ExpressionPredicate.TRUE;
		if (seasonalTheme != null && seasonalTheme != plugin.configSeasonalTheme)
			condition = ExpressionPredicate.FALSE;
		// Ensure there are no nulls in case of invalid configuration during development
		if (material == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid material");
			material = ModelOverride.NONE.material;
		}
		if (textureMaterial == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid textureMaterial");
			textureMaterial = ModelOverride.NONE.textureMaterial;
		}
		if (uvType == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid uvType");
			uvType = ModelOverride.NONE.uvType;
		}
		if (tzHaarRecolorType == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid tzHaarRecolorType");
			tzHaarRecolorType = ModelOverride.NONE.tzHaarRecolorType;
		}
		if (inheritTileColorType == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid inheritTileColorType");
			inheritTileColorType = ModelOverride.NONE.inheritTileColorType;
		} else if (!plugin.configRecolorGroundObjects) {
			inheritTileColorType = InheritTileColorType.NONE;
		}
		if (windDisplacementMode == null) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid windDisplacementMode");
			windDisplacementMode = ModelOverride.NONE.windDisplacementMode;
		}

		if (windDisplacementModifier < -3 || windDisplacementModifier > 3) {
			if (Props.DEVELOPMENT)
				throw new IllegalStateException("Invalid windDisplacementModifier (range is -3 to 3)");
			windDisplacementModifier = clamp(windDisplacementModifier, -3, 3);
		}

		modifiesVanillaTexture = textureMaterial.modifiesVanillaTexture;

		boolean disableTextures = !plugin.configModelTextures && !forceMaterialChanges;
		if (disableTextures) {
			if (material.modifiesVanillaTexture)
				material = Material.NONE;
			if (textureMaterial.modifiesVanillaTexture)
				textureMaterial = Material.NONE;
		}

		if (setHue != -1)
			minHue = maxHue = setHue;
		if (setSaturation != -1)
			minSaturation = maxSaturation = setSaturation;
		if (setLightness != -1)
			minLightness = maxLightness = setLightness;
		if (setAlpha != -1)
			minAlpha = maxAlpha = setAlpha;

		// Enforce sensible limits
		minHue = clamp(minHue, 0, 0x3F);
		maxHue = clamp(maxHue, 0, 0x3F);
		minSaturation = clamp(minSaturation, 0, 0x7);
		maxSaturation = clamp(maxSaturation, 0, 0x7);
		minLightness = clamp(minLightness, 0, 0x7F);
		maxLightness = clamp(maxLightness, 0, 0x7F);
		minAlpha = clamp(minAlpha, 0, 0xFF);
		maxAlpha = clamp(maxAlpha, 0, 0xFF);

		modifiesColor =
			shiftHue != 0 || minHue != 0 || maxHue != 0x3F ||
			shiftSaturation != 0 || minSaturation != 0 || maxSaturation != 0x7 ||
			shiftLightness != 0 || minLightness != 0 || maxLightness != 0x7F ||
			shiftAlpha != 0 || minAlpha != 0 || maxAlpha != 0xFF;
		modifiesAlpha = shiftAlpha != 0 || minAlpha != 0 || maxAlpha != 0xFF;

		if (areas == null)
			areas = new AABB[0];
		if (hideInAreas == null)
			hideInAreas = new AABB[0];

		mightHaveTransparency =
			material.hasTransparency ||
			textureMaterial.hasTransparency ||
			modifiesAlpha && minAlpha < 255 ||
			tzHaarRecolorType != TzHaarRecolorType.NONE;

		mightBeDoubleSided =
			doubleSidedFaces ||
			material.doubleSidedFaces ||
			textureMaterial.doubleSidedFaces;

		hide |= hideAsWaterEffect && plugin.configHideVanillaWaterEffects;

		if (materialOverrides != null) {
			var normalized = new HashMap<Material, ModelOverride>();
			for (var entry : materialOverrides.entrySet()) {
				var override = entry.getValue();
				override.normalize(plugin);
				if (!override.condition.test(plugin.vars))
					continue;
				if (disableTextures && override.modifiesVanillaTexture)
					continue;
				mightHaveTransparency |= override.mightHaveTransparency;
				mightBeDoubleSided |= override.mightBeDoubleSided;
				normalized.put(entry.getKey(), override);
			}
			if (normalized.isEmpty())
				normalized = null;
			materialOverrides = normalized;
		}

		if (colorOverrides != null) {
			int count = 0;
			for (int i = 0; i < colorOverrides.length; i++) {
				var override = colorOverrides[i];
				override.normalize(plugin);
				if (!override.condition.test(plugin.vars))
					continue;
				mightHaveTransparency |= override.mightHaveTransparency;
				mightBeDoubleSided |= override.mightBeDoubleSided;
				override.ahslCondition = parseAhslConditions(override.colors);
				colorOverrides[count++] = override;
			}
			colorOverrides = Arrays.copyOf(colorOverrides, count);
		}

		if (uvOrientationX == 0)
			uvOrientationX = uvOrientation;
		if (uvOrientationY == 0)
			uvOrientationY = uvOrientation;
		if (uvOrientationZ == 0)
			uvOrientationZ = uvOrientation;

		if (retainVanillaShadowsInPvm) {
			if (plugin.configVanillaShadowMode.retainInPvm)
				hideVanillaShadows = false;
			if (plugin.configVanillaShadowMode == VanillaShadowMode.PREFER_IN_PVM && hideHdShadowsInPvm)
				castShadows = false;
		}

		if (!castShadows && shadowOpacityThreshold == 0)
			shadowOpacityThreshold = 1;

		shadowNormalBias |= material.subsurface > 0 || textureMaterial.subsurface > 0;

		if (uvs != null && (uvs.length == 0 || uvs.length % 6 != 0))
			throw new IllegalArgumentException("uvs must contain six coordinates per triangle");

		if (materials != null) {
			if (faceOverrides == null) {
				var resolved = new ModelOverride[256];
				int faceCount = 0;
				int count = 0;
				for (int i = 0; i < materials.length; i++) {
					var override = materials[i];
					if (override == null)
						continue;

					var faces = override.faces;
					override.normalize(plugin);
					if (!override.condition.test(plugin.vars))
						continue;

					if (faces == null)
						throw new IllegalArgumentException("Custom material overrides must specify faces");
					for (var range : faces) {
						if (range == null || !range.isJsonPrimitive())
							throw new IllegalArgumentException("Invalid custom face range: " + range);
						String[] ends = range.getAsString().split("-", -1);
						int first = Integer.parseInt(ends[0]);
						int last = ends.length == 1 ? first : Integer.parseInt(ends[1]);
						if (ends.length > 2 || first < 0 || last < first || last >= HdPlugin.MAX_FACE_COUNT)
							throw new IllegalArgumentException("Invalid custom face range: " + range);
						faceCount = max(faceCount, last + 1);
						if (faceCount > resolved.length)
							resolved = Arrays.copyOf(resolved, ceilPow2(faceCount));
						for (int face = first; face <= last; face++) {
							if (resolved[face] != null)
								throw new IllegalArgumentException("Duplicate custom face: " + face);
							resolved[face] = override;
						}
					}
					materials[count++] = override;
				}
				materials = Arrays.copyOf(materials, count);
				faceOverrides = Arrays.copyOf(resolved, faceCount);
				for (int face = 0; face < faceOverrides.length; face++)
					if (faceOverrides[face] == null)
						faceOverrides[face] = this;
			}

			for (var override : materials) {
				override.normalize(plugin);
				mightHaveTransparency |= override.mightHaveTransparency;
				mightBeDoubleSided |= override.mightBeDoubleSided;
			}
		}

		if (!Props.DEVELOPMENT)
			faces = null;
	}

	public void clearIds() {
		areas = null;
		npcIds = null;
		objectIds = null;
		projectileIds = null;
		graphicsObjectIds = null;

		if (colorOverrides != null)
			for (var override : colorOverrides)
				override.clearIds();
	}

	/**
	 * Create the override which Vanilla+ uses in place of this one. Models are drawn as they are in vanilla,
	 * so this only keeps which textures are used for vanilla-textured faces, since that is how seasonal foliage
	 * is picked for each kind of tree, along with detail culling exemptions, which don't affect the look.
	 * This should be called after normalizing, so that 117 HD's own model textures have already been removed.
	 *
	 * @return an override which still needs to be normalized, or null if there's nothing left to keep
	 */
	@Nullable
	public ModelOverride vanillaPlusOverride() {
		Map<Material, ModelOverride> textureOverrides = null;
		if (materialOverrides != null) {
			for (var entry : materialOverrides.entrySet()) {
				var texture = entry.getValue().textureMaterial;
				if (texture == Material.NONE)
					continue;
				if (textureOverrides == null)
					textureOverrides = new HashMap<>();
				textureOverrides.put(entry.getKey(), new ModelOverride().textureMaterial(texture));
			}
		}

		if (textureMaterial == Material.NONE && textureOverrides == null && !disableDetailCulling)
			return null;

		return new ModelOverride()
			.description(description)
			.areas(areas)
			.npcIds(npcIds)
			.objectIds(objectIds)
			.projectileIds(projectileIds)
			.graphicsObjectIds(graphicsObjectIds)
			.textureMaterial(textureMaterial)
			.materialOverrides(textureOverrides)
			.disableDetailCulling(disableDetailCulling);
	}

	public ModelOverride copy() {
		var copy = new ModelOverride(
			description,
			condition,
			seasonalTheme,
			areas,
			npcIds,
			objectIds,
			projectileIds,
			graphicsObjectIds,
			material,
			textureMaterial,
			uvType,
			uvScale,
			uvOrientation,
			uvOrientationX,
			uvOrientationY,
			uvOrientationZ,
			rotate,
			hide,
			disableDetailCulling,
			retainVanillaUvs,
			forceMaterialChanges,
			flatNormals,
			upwardsNormals,
			hideVanillaShadows,
			retainVanillaShadowsInPvm,
			hideHdShadowsInPvm,
			castShadows,
			receiveShadows,
			terrainVertexSnap,
			doubleSidedFaces,
			undoVanillaShading,
			hideAsWaterEffect,
			terrainVertexSnapThreshold,
			shadowOpacityThreshold,
			shadowNormalBias,
			tzHaarRecolorType,
			inheritTileColorType,
			windDisplacementMode,
			windDisplacementModifier,
			invertDisplacementStrength,
			depthBias,
			disablePrioritySorting,
			heightOffset,
			model,
			uvs,
			materials,
			faces,
			setHue,
			shiftHue,
			minHue,
			maxHue,
			setSaturation,
			shiftSaturation,
			minSaturation,
			maxSaturation,
			setLightness,
			shiftLightness,
			minLightness,
			maxLightness,
			setAlpha,
			shiftAlpha,
			minAlpha,
			maxAlpha,
			hideInAreas,
			materialOverrides,
			colorOverrides,
			colors,
			isDummy,
			isGenerated,
			faceOverrides,
			areaOverrides,
			areaOverrideBounds,
			ahslCondition,
			mightHaveTransparency,
			mightBeDoubleSided,
			modifiesVanillaTexture,
			modifiesColor,
			modifiesAlpha,
			-1
		);
		if (faceOverrides != null) {
			// This is annoying, but since we depend on the fallback override matching this,
			// we need to copy the face overrides and replace these fallbacks with the copy
			copy.faceOverrides = Arrays.copyOf(faceOverrides, faceOverrides.length);
			for (int face = 0; face < faceOverrides.length; face++)
				if (faceOverrides[face] == this)
					copy.faceOverrides[face] = copy;
		}
		return copy;
	}

	private ModelOverride(boolean isDummy) {
		this();
		this.isDummy = isDummy;
	}

	private AhslPredicate parseAhslConditions(JsonElement element) {
		if (element == null)
			return ahsl -> false;

		JsonArray arr;
		if (element.isJsonArray()) {
			arr = element.getAsJsonArray();
		} else {
			arr = new JsonArray();
			arr.add(element);
		}

		AhslPredicate combinedPredicate = null;

		for (var el : arr) {
			if (el.isJsonNull())
				continue;
			if (!el.isJsonPrimitive()) {
				log.warn("Skipping unexpected HSL condition '{}' in override '{}'", el, description);
				continue;
			}

			AhslPredicate condition;
			var prim = el.getAsJsonPrimitive();
			if (prim.isBoolean()) {
				boolean bool = prim.getAsBoolean();
				condition = ahsl -> bool;
			} else if (prim.isNumber()) {
				try {
					int targetHsl = prim.getAsInt();
					condition = ahsl -> (ahsl & 0xFFFF) == targetHsl;
				} catch (Exception ex) {
					log.warn("Expected integer, but got {} in override '{}'", el, description);
					continue;
				}
			} else if (prim.isString()) {
				var expr = asExpression(parseExpression(prim.getAsString()));

				if (Props.DEVELOPMENT) {
					// Ensure all variables are defined
					final Set<String> knownVariables = Set.of("a", "h", "s", "l", "hsl", "ahsl");
					for (var variable : expr.variables)
						if (!knownVariables.contains(variable))
							throw new IllegalStateException(
								"Expression '" + prim.getAsString() + "' contains unknown variable '" + variable + "'");
				}

				var predicate = expr.toPredicate();
				condition = ahsl -> predicate.test(key -> {
					switch (key) {
						case "a":
							return ahsl >>> 16 & 0xFF;
						case "h":
							return ahsl >>> 10 & 0x3F;
						case "s":
							return ahsl >>> 7 & 0x7;
						case "l":
							return ahsl & 0x7F;
						case "ahsl":
							return ahsl;
						case "hsl":
							return ahsl & 0xFFFF;
						default:
							assert false : "Unexpected variable: " + key;
							return 0;
					}
				});
			} else {
				log.warn("Skipping unexpected HSL condition primitive '{}' in override '{}'", el, description);
				continue;
			}

			if (combinedPredicate == null) {
				combinedPredicate = condition;
			} else {
				var prev = combinedPredicate;
				combinedPredicate = ahsl -> prev.test(ahsl) || condition.test(ahsl);
			}
		}

		if (combinedPredicate == null)
			return ahsl -> false;

		return combinedPredicate;
	}

	public void computeModelUvw(float[] out, int i, float x, float y, float z, int orientation) {
		float rad, cos, sin;
		float temp;
		if (orientation % 2048 != 0) {
			// Reverse baked vertex rotation
			rad = orientation * JAU_TO_RAD;
			cos = cos(rad);
			sin = sin(rad);
			temp = x * sin + z * cos;
			x = x * cos - z * sin;
			z = temp;
		}

		x = (x / LOCAL_TILE_SIZE + .5f) / uvScale;
		y = (y / LOCAL_TILE_SIZE + .5f) / uvScale;
		z = (z / LOCAL_TILE_SIZE + .5f) / uvScale;

		uvType.computeModelUvw(out, i, x, y, z);

		if (uvOrientation % 2048 != 0) {
			rad = uvOrientation * JAU_TO_RAD;
			cos = cos(rad);
			sin = sin(rad);
			x = out[i] - .5f;
			z = out[i + 1] - .5f;
			temp = x * sin + z * cos;
			x = x * cos - z * sin;
			z = temp;
			out[i] = x + .5f;
			out[i + 1] = z + .5f;
		}
	}

	public boolean hasCustomUvs(Model model) {
		if (uvs == null)
			return false;
		if (uvs.length != model.getFaceCount() * 6) {
			if (Props.DEVELOPMENT) {
				log.warn(
					"Mismatch between face count ({}) and UV count ({}) in model override: {}",
					model.getFaceCount() * 6,
					uvs.length,
					this
				);
			}
			return false;
		}

		return true;
	}

	public void fillCustomUvs(float[] out, int face) {
		for (int i = 0; i < 3; i++) {
			out[i * 4] = uvs[face * 6 + i * 2];
			out[i * 4 + 1] = uvs[face * 6 + i * 2 + 1];
			out[i * 4 + 2] = 0;
		}
	}

	public void fillUvsForFace(float[] out, Model model, int orientation, UvType uvType, int face, float[] workingSpace) {
		switch (uvType) {
			case WORLD_XY:
			case WORLD_XZ:
			case WORLD_YZ:
				uvType.computeWorldUvw(out, 0, uvScale);
				uvType.computeWorldUvw(out, 4, uvScale);
				uvType.computeWorldUvw(out, 8, uvScale);
				break;
			case MODEL_XY:
			case MODEL_XY_MIRROR_A:
			case MODEL_XY_MIRROR_B:
			case MODEL_XZ:
			case MODEL_XZ_MIRROR_A:
			case MODEL_XZ_MIRROR_B:
			case MODEL_YZ:
			case MODEL_YZ_MIRROR_A:
			case MODEL_YZ_MIRROR_B: {
				final float[] vertexX = model.getVerticesX();
				final float[] vertexY = model.getVerticesY();
				final float[] vertexZ = model.getVerticesZ();
				final int triA = model.getFaceIndices1()[face];
				final int triB = model.getFaceIndices2()[face];
				final int triC = model.getFaceIndices3()[face];

				computeModelUvw(out, 0, vertexX[triA], vertexY[triA], vertexZ[triA], orientation);
				computeModelUvw(out, 4, vertexX[triB], vertexY[triB], vertexZ[triB], orientation);
				computeModelUvw(out, 8, vertexX[triC], vertexY[triC], vertexZ[triC], orientation);
				break;
			}
			case BOX:
				computeBoxUvw(out, model, orientation, face, workingSpace);
				break;
			case VANILLA: {
				final byte[] textureFaces = model.getTextureFaces();
				int texFace = textureFaces == null ? -1 : textureFaces[face];
				if (texFace != -1) {
					texFace &= 0xff;

					final float[] vertexX = model.getVerticesX();
					final float[] vertexY = model.getVerticesY();
					final float[] vertexZ = model.getVerticesZ();
					final int texA = model.getTexIndices1()[texFace];
					final int texB = model.getTexIndices2()[texFace];
					final int texC = model.getTexIndices3()[texFace];

					out[0] = vertexX[texA];
					out[1] = vertexY[texA];
					out[2] = vertexZ[texA];
					out[4] = vertexX[texB];
					out[5] = vertexY[texB];
					out[6] = vertexZ[texB];
					out[8] = vertexX[texC];
					out[9] = vertexY[texC];
					out[10] = vertexZ[texC];
				}
				break;
			}
			case GEOMETRY:
			default:
				out[0] = 0;
				out[1] = 0;
				out[2] = 0;
				out[4] = 1;
				out[5] = 0;
				out[6] = 0;
				out[8] = 0;
				out[9] = 1;
				out[10] = 0;
				break;
		}
	}

	@SuppressWarnings({ "PointlessArithmeticExpression", "UnnecessaryLocalVariable" })
	private void computeBoxUvw(float[] out, Model model, int modelOrientation, int face, float[] workingSpace) {
		final float[] verticesX = model.getVerticesX();
		final float[] verticesY = model.getVerticesY();
		final float[] verticesZ = model.getVerticesZ();

		final float[] v = workingSpace;
		int vidx;
		vidx = model.getFaceIndices1()[face];
		v[0 * 3 + 0] = verticesX[vidx];
		v[0 * 3 + 1] = verticesY[vidx];
		v[0 * 3 + 2] = verticesZ[vidx];
		vidx = model.getFaceIndices2()[face];
		v[1 * 3 + 0] = verticesX[vidx];
		v[1 * 3 + 1] = verticesY[vidx];
		v[1 * 3 + 2] = verticesZ[vidx];
		vidx = model.getFaceIndices3()[face];
		v[2 * 3 + 0] = verticesX[vidx];
		v[2 * 3 + 1] = verticesY[vidx];
		v[2 * 3 + 2] = verticesZ[vidx];

		float rad, cos, sin;
		float temp;
		if (modelOrientation % 2048 != 0) {
			// Reverse baked vertex rotation
			rad = modelOrientation * JAU_TO_RAD;
			cos = cos(rad);
			sin = sin(rad);

			for (int i = 0; i < 3; i++) {
				temp = v[i * 3] * sin + v[i * 3 + 2] * cos;
				v[i * 3] = v[i * 3] * cos - v[i * 3 + 2] * sin;
				v[i * 3 + 2] = temp;
			}
		}

		for (int i = 0; i < 3; i++) {
			v[i * 3] = (v[i * 3] / LOCAL_TILE_SIZE + .5f) / uvScale;
			v[i * 3 + 1] = (v[i * 3 + 1] / LOCAL_TILE_SIZE + .5f) / uvScale;
			v[i * 3 + 2] = (v[i * 3 + 2] / LOCAL_TILE_SIZE + .5f) / uvScale;
		}

		// Compute face normal as cross(v[1] - v[0], v[2] - v[0])
		float nx = (v[3 + 1] - v[1]) * (v[6 + 2] - v[2]) - (v[3 + 2] - v[2]) * (v[6 + 1] - v[1]);
		float ny = (v[3 + 2] - v[2]) * (v[6 + 0] - v[0]) - (v[3 + 0] - v[0]) * (v[6 + 2] - v[2]);
		float nz = (v[3 + 0] - v[0]) * (v[6 + 1] - v[1]) - (v[3 + 1] - v[1]) * (v[6 + 0] - v[0]);
		float absNx = abs(nx);
		float absNy = abs(ny);
		float absNz = abs(nz);

		out[2] = out[6] = out[10] = 0;
		if (absNx > absNy && absNx > absNz) {
			// YZ plane
			float flip = sign(nx);
			for (int tri = 0; tri < 3; tri++) {
				out[tri * 4] = flip * -v[tri * 3 + 2];
				out[tri * 4 + 1] = v[tri * 3 + 1];
			}

			if (uvOrientationX % 2048 != 0) {
				rad = uvOrientationX * JAU_TO_RAD;
				cos = cos(rad);
				sin = sin(rad);

				for (int i = 0; i < 3; i++) {
					int j = i * 4;
					v[i * 3] = out[j] - .5f;
					v[i * 3 + 2] = out[j + 1] - .5f;
					temp = v[i * 3] * sin + v[i * 3 + 2] * cos;
					v[i * 3] = v[i * 3] * cos - v[i * 3 + 2] * sin;
					v[i * 3 + 2] = temp;
					out[j] = v[i * 3] + .5f;
					out[j + 1] = v[i * 3 + 2] + .5f;
				}
			}
		} else if (absNy > absNx && absNy > absNz) {
			// XZ
			float flip = sign(ny);
			for (int tri = 0; tri < 3; tri++) {
				out[tri * 4] = flip * -v[tri * 3];
				out[tri * 4 + 1] = v[tri * 3 + 2];
			}

			if (uvOrientationY % 2048 != 0) {
				rad = uvOrientationY * JAU_TO_RAD;
				cos = cos(rad);
				sin = sin(rad);

				for (int i = 0; i < 3; i++) {
					int j = i * 4;
					v[i * 3] = out[j] - .5f;
					v[i * 3 + 2] = out[j + 1] - .5f;
					temp = v[i * 3] * sin + v[i * 3 + 2] * cos;
					v[i * 3] = v[i * 3] * cos - v[i * 3 + 2] * sin;
					v[i * 3 + 2] = temp;
					out[j] = v[i * 3] + .5f;
					out[j + 1] = v[i * 3 + 2] + .5f;
				}
			}
		} else {
			// XY
			float flip = sign(nz);
			for (int tri = 0; tri < 3; tri++) {
				out[tri * 4] = flip * v[tri * 3];
				out[tri * 4 + 1] = v[tri * 3 + 1];
			}

			if (uvOrientationZ % 2048 != 0) {
				rad = uvOrientationZ * JAU_TO_RAD;
				cos = cos(rad);
				sin = sin(rad);

				for (int i = 0; i < 3; i++) {
					int j = i * 4;
					v[i * 3] = out[j] - .5f;
					v[i * 3 + 2] = out[j + 1] - .5f;
					temp = v[i * 3] * sin + v[i * 3 + 2] * cos;
					v[i * 3] = v[i * 3] * cos - v[i * 3 + 2] * sin;
					v[i * 3 + 2] = temp;
					out[j] = v[i * 3] + .5f;
					out[j + 1] = v[i * 3 + 2] + .5f;
				}
			}
		}
	}

	public void applyRotation(Model model) {
		switch (rotate) {
			case 0:
				break;
			case 90:
				model.rotateY90Ccw();
				break;
			case 180:
				model.rotateY180Ccw();
				break;
			case 270:
				model.rotateY270Ccw();
				break;
			default:
				log.debug(
					"Unsupported rotation of {} degrees in model override: '{}'",
					rotate,
					description
				);
				break;
		}
	}

	public void revertRotation(Model model) {
		switch (rotate) {
			case 90:
				model.rotateY270Ccw();
				break;
			case 180:
				model.rotateY180Ccw();
				break;
			case 270:
				model.rotateY90Ccw();
				break;
		}
	}

	public int modifyAlpha(int alpha) {
		return clamp(alpha + shiftAlpha, minAlpha, maxAlpha);
	}

	public int modifyColor(int jagexHsl) {
		int h = jagexHsl >> 10 & 0x3F;
		h = clamp(h + shiftHue, minHue, maxHue);

		int s = jagexHsl >> 7 & 7;
		s = clamp(s + shiftSaturation, minSaturation, maxSaturation);

		int l = jagexHsl & 0x7F;
		l = clamp(l + shiftLightness, minLightness, maxLightness);

		return h << 10 | s << 7 | l;
	}

	@Nullable
	public final ModelOverride testColorOverrides(int ahsl) {
		ModelOverride override = null;
		final long packedAhl = cachedColorOverrideAhsl;
		if (packedAhl != -1 && ahsl == (int) packedAhl)
			override = colorOverrides[(int) (packedAhl >> 32)];

		if (override == null) {
			final int len = colorOverrides.length;
			for (int i = 0; i < len; ++i) {
				final var inner = colorOverrides[i];
				if (inner.ahslCondition.test(ahsl)) {
					cachedColorOverrideAhsl = ahsl | (long) i << 32;
					override = inner;
					break;
				}
			}
		}

		return override;
	}
}
