package rs117.hd.scene.tile_overrides;

import com.google.gson.JsonElement;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.scene.AreaManager;
import rs117.hd.scene.areas.Area;
import rs117.hd.scene.ground_materials.GroundMaterial;
import rs117.hd.scene.water_types.WaterType;
import rs117.hd.utils.ExpressionParser;
import rs117.hd.utils.ExpressionPredicate;
import rs117.hd.utils.HDVariables;
import rs117.hd.utils.Props;
import rs117.hd.utils.VariableSupplier;

import static rs117.hd.utils.ExpressionParser.asExpression;
import static rs117.hd.utils.ExpressionParser.parseExpression;
import static rs117.hd.utils.MathUtils.*;

@Slf4j
@NoArgsConstructor
@AllArgsConstructor
public class TileOverride {
	public static final int OVERLAY_FLAG = 1 << 31;
	public static final TileOverride NONE = new TileOverride("NONE", GroundMaterial.DIRT);

	@Nullable
	public String name;
	public String description;
	@JsonAdapter(AreaManager.Adapter.class)
	public Area area = Area.NONE;
	public int[] overlayIds;
	public int[] underlayIds;
	@JsonAdapter(ExpressionParser.PredicateAdapter.class)
	public ExpressionPredicate condition = ExpressionPredicate.TRUE;
	@JsonAdapter(GroundMaterial.Adapter.class)
	public GroundMaterial groundMaterial = GroundMaterial.NONE;
	@JsonAdapter(WaterType.Adapter.class)
	public WaterType waterType = WaterType.NONE;
	public boolean blended = true;
	public boolean blendedAsOpposite;
	public boolean forced;
	public boolean depthTested;
	public boolean doubleSidedFaces;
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
	public int uvOrientation;
	public float uvScale = 1;
	public int heightOffset;
	@SerializedName("replacements")
	public LinkedHashMap<String, JsonElement> rawReplacements;

	public transient int index;
	public transient int[] ids;
	public transient boolean queriedAsOverlay;
	public transient TileOverride replacement;
	public transient boolean seasonal;
	@Nonnull
	private transient List<Map.Entry<ExpressionPredicate, TileOverride>> replacements = Collections.emptyList();
	@Nonnull
	private transient List<TileOverride> seasonalReplacements = Collections.emptyList();

	private TileOverride(@Nullable String name, GroundMaterial groundMaterial) {
		this.name = name;
		this.groundMaterial = groundMaterial;
		this.index = Integer.MAX_VALUE; // Prioritize any-match overrides over this
	}

	@Override
	public String toString() {
		if (name != null)
			return name;
		if (description != null)
			return description;
		if (area != null)
			return area.name;
		return "Unnamed";
	}

	public boolean isConstant() {
		return replacements.isEmpty();
	}

	public void normalize(TileOverride[] allOverrides, VariableSupplier constants) {
		if (condition == null)
			condition = ExpressionPredicate.TRUE;

		int numOverlays = overlayIds == null ? 0 : overlayIds.length;
		int numUnderlays = underlayIds == null ? 0 : underlayIds.length;
		int numIds = numOverlays + numUnderlays;
		if (numIds > 0) {
			ids = new int[numOverlays + numUnderlays];
			int i = 0;
			for (int j = 0; j < numOverlays; j++) {
				int id = overlayIds[j];
				ids[i++] = OVERLAY_FLAG | id;
			}
			for (int j = 0; j < numUnderlays; j++) {
				int id = underlayIds[j];
				ids[i++] = id;
			}
		}

		if (area == null) {
			log.warn("Undefined area in tile override: {}", this);
			area = Area.NONE;
		}
		if (groundMaterial == null) {
			log.warn("Undefined ground material in tile override: {}", this);
			groundMaterial = GroundMaterial.NONE;
		}
		if (waterType == null) {
			log.warn("Undefined water type in tile override: {}", this);
			waterType = WaterType.NONE;
		}

		if (forced) {
			// Replace hidden tiles with white by default
			minHue = maxHue = minSaturation = maxSaturation = 0;
			minLightness = maxLightness = 127;
		}

		if (setHue != -1)
			minHue = maxHue = setHue;
		if (setSaturation != -1)
			minSaturation = maxSaturation = setSaturation;
		if (setLightness != -1)
			minLightness = maxLightness = setLightness;

		// Enforce sensible limits
		minHue = clamp(minHue, 0, 0x3F);
		maxHue = clamp(maxHue, 0, 0x3F);
		minSaturation = clamp(minSaturation, 0, 0x7);
		maxSaturation = clamp(maxSaturation, 0, 0x7);
		minLightness = clamp(minLightness, 0, 0x7F);
		maxLightness = clamp(maxLightness, 0, 0x7F);

		// Convert UV scale to reciprocal, so we can multiply instead of dividing later
		uvScale = 1 / uvScale;

		if (rawReplacements != null) {
			replacements = new ArrayList<>();
			boolean isAlwaysReplaced = false;
			for (var entry : rawReplacements.entrySet()) {
				var name = entry.getKey();
				TileOverride replacement = null;
				if (name == null) {
					assert false : "Null is reserved for future use";
					replacement = NONE;
				} else if (name.equals(NONE.name)) {
					replacement = NONE;
				} else {
					for (var other : allOverrides) {
						if (name.equals(other.name)) {
							replacement = other;
							break;
						}
					}
					if (replacement == null) {
						replacement = NONE;
						// Technically, we could allow nulls, but it's indistinguishable from a parsing error atm
						if (Props.DEVELOPMENT)
							throw new IllegalStateException("Unknown tile override: '" + name + "'");
					}
				}

				var expression = ExpressionParser.mergeJsonExpressions("||", entry.getValue());
				var result = parseExpression(expression, constants);
				if (Props.DEVELOPMENT && result instanceof ExpressionParser.Expression) {
					var expr = (ExpressionParser.Expression) result;
					// Ensure all variables are defined
					var acceptedVariables = Set.of("h", "s", "l");
					for (var variable : expr.variables)
						if (!acceptedVariables.contains(variable))
							throw new IllegalStateException(String.format(
								"Expression '%s' contains unknown variable '%s'. Accepted variables: %s",
								expr, variable, String.join(", ", acceptedVariables)
							));
				}

				ExpressionPredicate predicate;
				boolean isConstant = result instanceof Boolean;
				if (isConstant) {
					if (!(boolean) result)
						continue; // Skip replacement conditions that are always false
					predicate = ExpressionPredicate.TRUE;
				} else {
					predicate = asExpression(result).toPredicate();
				}

				replacements.add(Map.entry(predicate, replacement));
				// Keep track of reachable replacements which depend on the seasonal theme
				if (!isAlwaysReplaced && dependsOnSeasonalTheme(expression)) {
					if (seasonalReplacements.isEmpty())
						seasonalReplacements = new ArrayList<>();
					seasonalReplacements.add(replacement);
				}
				isAlwaysReplaced |= isConstant;

				// Skip parsing the remaining unnecessary replacements, unless in development mode, where we want to parse all anyway
				if (isConstant && !Props.DEVELOPMENT)
					break;
			}
		}
	}

	private static boolean dependsOnSeasonalTheme(String expression) {
		var unresolved = parseExpression(expression);
		return
			unresolved instanceof ExpressionParser.Expression &&
			((ExpressionParser.Expression) unresolved).variables.contains(HDVariables.VAR_SEASONAL_THEME);
	}

	/**
	 * Mark overrides which only apply due to the current seasonal theme, along with any overrides they may be replaced by.
	 * Requires the overrides to be normalized first.
	 */
	public static void markSeasonalOverrides(TileOverride[] overrides) {
		for (var override : overrides)
			for (var replacement : override.seasonalReplacements)
				replacement.markSeasonal();
	}

	private void markSeasonal() {
		if (seasonal || this == NONE)
			return;
		seasonal = true;
		for (var entry : replacements) {
			entry.getValue().markSeasonal();
			// Any further replacements can't be reached
			if (entry.getKey() == ExpressionPredicate.TRUE)
				break;
		}
	}

	/**
	 * Strip everything except for color adjustments, leaving tiles textured and shaped as they are in vanilla.
	 */
	public void keepOnlyColorAdjustments() {
		groundMaterial = GroundMaterial.NONE;
		waterType = WaterType.NONE;
		blended = true;
		blendedAsOpposite = false;
		forced = false;
		depthTested = false;
		doubleSidedFaces = false;
		uvOrientation = 0;
		uvScale = 1;
		heightOffset = 0;
	}

	public TileOverride resolveConstantReplacements() {
		// Check if the override always resolves to the same replacement override
		var override = this;
		// Enhanced for loop here causes the original iterator to be used without replacements
		for (int i = 0; i < override.replacements.size(); i++) {
			var entry = override.replacements.get(i);
			var predicate = entry.getKey();
			// Stop on the first non-constant predicate
			if (predicate != ExpressionPredicate.TRUE)
				break;

			override = entry.getValue();
		}

		return override;
	}

	public TileOverride resolveReplacements(VariableSupplier vars) {
		var replacement = resolveNextReplacement(vars);
		if (replacement == this)
			return replacement;
		return replacement.resolveReplacements(vars);
	}

	public TileOverride resolveNextReplacement(VariableSupplier vars) {
		for (var entry : replacements) {
			if (!entry.getKey().test(vars))
				continue;

			var replacement = entry.getValue();
			if (replacement == null)
				replacement = NONE;

			replacement.queriedAsOverlay = queriedAsOverlay;
			return replacement;
		}

		return this;
	}

	public int modifyColor(int jagexHsl) {
		int h = jagexHsl >> 10 & 0x3F;
		h += shiftHue;
		h = clamp(h, minHue, maxHue);

		int s = jagexHsl >> 7 & 7;
		s += shiftSaturation;
		s = clamp(s, minSaturation, maxSaturation);

		int l = jagexHsl & 0x7F;
		l += shiftLightness;
		l = clamp(l, minLightness, maxLightness);

		return h << 10 | s << 7 | l;
	}
}
