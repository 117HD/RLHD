/*
 * Color utility functions
 * Written in 2023 by Hooder <ahooder@protonmail.com>
 * To the extent possible under law, the author(s) have dedicated all copyright and related and neighboring rights
 * to this software to the public domain worldwide. This software is distributed without any warranty.
 * You should have received a copy of the CC0 Public Domain Dedication along with this software.
 * If not, see <http://creativecommons.org/publicdomain/zero/1.0/>.
 */
package rs117.hd.utils;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.awt.Color;
import java.io.IOException;
import java.util.Arrays;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.utils.GsonUtils.DelegateFloatAdapter;

import static rs117.hd.utils.MathUtils.*;

public class ColorUtils {
	private static final float EPS = 1e-4f;

	public static final float[] LINEAR_SRGB_LUMINANCE_COEFFICIENTS = { .2126f, .7152f, .0722f };

	// Approximate mesopic vision
	public static final float[] MESOPIC_TINT = { .85f, .95f, 1.15f };

	private static final float HAZE_OPTICAL_DEPTH = .08f;
	// Reference Rayleigh extinction plus neutral haze; independent of authored environment lighting.
	public static final float[] ATMOSPHERIC_OPTICAL_DEPTH = {
		log(1 + 2 * .026f) + HAZE_OPTICAL_DEPTH,
		log(1 + 2 * .053f) + HAZE_OPTICAL_DEPTH,
		log(1 + 2 * .136f) + HAZE_OPTICAL_DEPTH
	};

	/**
	 * Row-major transforms between CIE XYZ (D65) and linear sRGB.
	 * Coefficients are the sRGB matrices from
	 * <a href="https://www.w3.org/TR/css-color-4/#color-conversion-code">CSS Color Module Level 4</a>
	 */
	private static final float[] RGB_TO_XYZ_MATRIX = {
		.4123908f, .35758434f, .1804808f,
		.212639f, .7151687f, .07219232f,
		.01933082f, .11919478f, .95053215f
	};
	private static final float[] XYZ_TO_RGB_MATRIX = {
		3.24097f, -1.5373832f, -.49861076f,
		-.96924365f, 1.8759675f, .041555058f,
		.05563008f, -.20397696f, 1.0569715f
	};

	/**
	 * Linear sRGB (D65) <-> Oklab's LMS basis.
	 * https://bottosson.github.io/posts/oklab/#converting-from-linear-srgb-to-oklab
	 */
	private static final float[] LINEAR_SRGB_TO_LMS = {
		0.4122214708f, 0.5363325363f, 0.0514459929f,
		0.2119034982f, 0.6806995451f, 0.1073969566f,
		0.0883024619f, 0.2817188376f, 0.6299787005f
	};

	private static final float[] LMS_TO_LINEAR_SRGB = {
		+4.0767416621f, -3.3077115913f, +0.2309699292f,
		-1.2684380046f, +2.6097574011f, -0.3413193965f,
		-0.0041960863f, -0.7034186147f, +1.7076147010f
	};

	// Java Implementation of GLSL from https://www.shadertoy.com/view/fsXcz4
	// https://community.acescentral.com/t/some-reflections-and-experiments/4237
	private static final float TONEMAP_SOFTNESS_SCALE = .2f;
	private static final float TONEMAP_EPSILON = 1e-6f;

	private static final float[][] CENTER_PURITY_MATRIX = {
		{ 2.26775149f, -1.43293879f, .1651873f },
		{ -.98535505f, 2.1260072f, -.14065215f },
		{ -.02501605f, -.26349465f, 1.2885107f }
	};

	// Rows projecting LMS onto the chroma axes
	private static final float[] U_ROW;
	private static final float[] V_ROW;

	static {
		float[] r = linearSrgbToLmsCbrt(1, 0, 0);
		float[] g = linearSrgbToLmsCbrt(0, 1, 0);
		float[] b = linearSrgbToLmsCbrt(0, 0, 1);

		float[] u = divide(subtract(r, g), sqrt(2));
		float[] v = divide(subtract(add(r, g), multiply(b, 2)), sqrt(6));

		float det = sum(cross(u, v));
		U_ROW = divide(cross(v, vec3(1)), det);
		V_ROW = divide(cross(vec3(1), u), det);
	}

	public static float calculateC(float[] lms) { return length(dot(U_ROW, lms), dot(V_ROW, lms)); }

	/** Returns { center, purity } */
	public static float[] findCenterAndPurity(float[] lms) {
		final float[] x = vec3(
			dot(CENTER_PURITY_MATRIX[0], lms),
			dot(CENTER_PURITY_MATRIX[1], lms),
			dot(CENTER_PURITY_MATRIX[2], lms)
		);

		final float xMin = min(x);
		final float xMax = max(x);
		final float c = .5f * (xMax + xMin);
		final float s = xMax - xMin;
		if (s < TONEMAP_EPSILON)
			return vec2(c, 0);

		final float[] y = divide(subtract(x, vec3(c)), s);
		final float cSmooth = c + avg(pow(y, 3)) * s;
		final float[] d = subtract(x, vec3(cSmooth));
		return vec2(cSmooth, sqrt(dot(d) / 2));
	}

	/** Returns { S, T } */
	public static float[] approximateShape() {
		final float m = -TONEMAP_SOFTNESS_SCALE * .2f;
		final float s = 1 + TONEMAP_SOFTNESS_SCALE;

		final float[][] corners = {
			{ 1, 0, 0 }, { 1, 1, 0 }, { 0, 1, 0 },
			{ 0, 1, 1 }, { 0, 0, 1 }, { 1, 0, 1 }
		};

		final float[][] mc = new float[corners.length][];
		float[] st = vec2(1000);

		for (int i = 0; i < corners.length; i++) {
			float[] lms = linearSrgbToLmsCbrt(add(multiply(corners[i], s), vec3(m)));
			float M = findCenterAndPurity(lms)[0];
			float C = calculateC(lms);
			mc[i] = vec2(M, C);

			float[] stNew = divide(vec2(M, 1 - M), C);
			stNew = add(stNew, multiply(square(stNew), 3 * C));
			st = min(st, stNew);
		}

		float scale = 0;
		for (int i = 0; i < mc.length; i++) {
			final float[] p = mc[i];
			float cNew = 1 / (st[0] / p[0] + st[1] / (1 - p[0]));
			scale = max(p[1] / cNew, scale);
		}

		return divide(st, scale);
	}

	/**
	 * Approximate UV coordinates in the CIE 1960 UCS color space from a color temperature specified in degrees Kelvin.
	 * @param kelvin temperature in degrees Kelvin. Valid from 1000 to 15000.
	 * @see <a href="https://doi.org/10.1002/col.5080100109">
	 *     Krystek, M. (1985). An algorithm to calculate correlated colour temperature.
	 *     Color Research & Application, 10(1), 38–40. doi:10.1002/col.5080100109
	 * </a>
	 * @return UV coordinates in the UCS color space
	 */
	public static float[] colorTemperatureToLinearRgb(double kelvin) {
		// UV coordinates in CIE 1960 UCS color space
		double[] uv = new double[] {
			(0.860117757 + 1.54118254e-4 * kelvin + 1.28641212e-7 * kelvin * kelvin)
				/ (1 + 8.42420235e-4 * kelvin + 7.08145163e-7 * kelvin * kelvin),
			(0.317398726 + 4.22806245e-5 * kelvin + 4.20481691e-8 * kelvin * kelvin)
				/ (1 - 2.89741816e-5 * kelvin + 1.61456053e-7 * kelvin * kelvin)
		};

		// xy coordinates in CIES 1931 xyY space
		double divisor = 2 * uv[0] - 8 * uv[1] + 4;
		double[] xy = new double[] { 3 * uv[0] / divisor,  2 * uv[1] / divisor };

		// CIE XYZ space
		float Y = 1;
		float[] XYZ = { (float) (xy[0] * Y / xy[1]), Y, (float) ((1 - xy[0] - xy[1]) * Y / xy[1]) };

		return XYZtoRGB(XYZ);
	}

	/**
	 * Transform from CIE 1931 XYZ color space to linear RGB.
	 * @param XYZ coordinates
	 * @return linear RGB coordinates
	 */
	public static float[] XYZtoRGB(float... XYZ) {
		float[] RGB = new float[3];
		mat3MulVec3(RGB, XYZ_TO_RGB_MATRIX, XYZ);
		return RGB;
	}

	/**
	 * Transform from linear RGB to CIE 1931 XYZ color space.
	 * @param RGB linear RGB color coordinates
	 * @return XYZ color coordinates
	 */
	public static float[] RGBtoXYZ(float... RGB) {
		float[] XYZ = new float[3];
		mat3MulVec3(XYZ, RGB_TO_XYZ_MATRIX, RGB);
		return XYZ;
	}

	public static float[] linearSrgbToLms(float... RGB) {
		final float[] LMS = new float[3];
		mat3MulVec3(LMS, LINEAR_SRGB_TO_LMS, RGB);
		return LMS;
	}

	public static float[] lmsToLinearSrgb(float... RGB) {
		final float[] SRGB = new float[3];
		mat3MulVec3(SRGB, LMS_TO_LINEAR_SRGB, RGB);
		return SRGB;
	}

	public static float[] linearSrgbToLmsCbrt(float... RGB) {
		final float[] lms = linearSrgbToLms(RGB);
		return multiply(sign(lms), pow(abs(lms), vec3(1.0f / 3.0f)));
	}

	public static float[] lmsCbrtToLinearSrgb(float... lmsCbrt) {
		return lmsToLinearSrgb(pow(lmsCbrt, 3));
	}

	private static void mat3MulVec3(float[] out, float[] m, float[] v) {
		out[0] = m[0] * v[0] + m[1] * v[1] + m[2] * v[2];
		out[1] = m[3] * v[0] + m[4] * v[1] + m[5] * v[2];
		out[2] = m[6] * v[0] + m[7] * v[1] + m[8] * v[2];
	}

	// Conversion functions to and from sRGB and linear color space.
	// The implementation is based on the sRGB EOTF given in the Khronos Data Format Specification.
	// Source: https://web.archive.org/web/20220808015852/https://registry.khronos.org/DataFormat/specs/1.3/dataformat.1.3.pdf
	// Page number 130 (146 in the PDF)
	public static float linearToSrgb(float c) {
		return c <= 0.0031308f ?
			c * 12.92f :
			1.055f * pow(c, 1 / 2.4f) - 0.055f;
	}

	public static float srgbToLinear(float c) {
		return c <= 0.04045f ?
			c / 12.92f :
			pow((c + 0.055f) / 1.055f, 2.4f);
	}

	public static float[] linearToSrgb(float... c) {
		assert c.length <= 3;
		float[] result = new float[c.length];
		for (int i = 0; i < c.length; i++)
			result[i] = linearToSrgb(c[i]);
		return result;
	}

	public static float[] srgbToLinear(float... c) {
		assert c.length <= 3;
		float[] result = new float[c.length];
		for (int i = 0; i < c.length; i++)
			result[i] = srgbToLinear(c[i]);
		return result;
	}

	/**
	 * Calculate the linear luminance of a linear sRGB color.
	 */
	public static float linearSrgbLuminance(float[] linearSrgb) {
		return dot(linearSrgb, LINEAR_SRGB_LUMINANCE_COEFFICIENTS, 3);
	}

	/**
	 * Approximate downward single scattering relative to overhead, already-attenuated directional light.
	 */
	public static void deriveAmbientLight(float[] out, float[] directionalColor) {
		for (int i = 0; i < 3; i++)
			out[i] = directionalColor[i] * .5f * (exp(ATMOSPHERIC_OPTICAL_DEPTH[i]) - 1);
	}

	/**
	 * Apply an approximate color shift due to mesopic vision, in linear sRGB, preserving luminance.
	 */
	public static void applyMesopicShift(float[] out) {
		float luminance = linearSrgbLuminance(out);
		for (int i = 0; i < 3; i++)
			out[i] = out[i] * MESOPIC_TINT[i];
		float shiftedLuminance = linearSrgbLuminance(out);
		if (shiftedLuminance > 0)
			multiply(out, out, luminance / shiftedLuminance);
	}

	/**
	 * Approximately invert the color shift due to mesopic vision, in linear sRGB, preserving luminance.
	 */
	public static void invertMesopicShift(float[] out) {
		float luminance = linearSrgbLuminance(out);
		for (int i = 0; i < 3; i++)
			out[i] = out[i] / MESOPIC_TINT[i];
		float shiftedLuminance = linearSrgbLuminance(out);
		if (shiftedLuminance > 0)
			multiply(out, out, luminance / shiftedLuminance);
	}

	/**
	 * Convert sRGB in the range 0-1 to HSL in the range 0-1.
	 *
	 * @param srgb float[3]
	 * @return hsl float[3]
	 * @link <a href="https://web.archive.org/web/20230619214343/https://en.wikipedia.org/wiki/HSL_and_HSV#Color_conversion_formulae">Wikipedia: HSL and HSV</a>
	 */
	public static float[] srgbToHsl(float... srgb) {
		float V = max(srgb);
		float X_min = min(srgb);
		float C = V - X_min;

		float H = 0;
		if (C > 0) {
			if (V == srgb[0]) {
				H = mod((srgb[1] - srgb[2]) / C, 6);
			} else if (V == srgb[1]) {
				H = (srgb[2] - srgb[0]) / C + 2;
			} else {
				H = (srgb[0] - srgb[1]) / C + 4;
			}
			assert H >= 0 && H <= 6;
		}

		float L = (V + X_min) / 2;
		float divisor = 1 - abs(2 * L - 1);
		float S_L = abs(divisor) < EPS ? 0 : C / divisor;
		return vec(H / 6, S_L, L);
	}

	/**
	 * Convert HSL in the range 0-1 to sRGB in the range 0-1.
	 *
	 * @param hsl float[3]
	 * @return srgb float[3]
	 * @link <a href="https://web.archive.org/web/20230619214343/https://en.wikipedia.org/wiki/HSL_and_HSV#Color_conversion_formulae">Wikipedia: HSL and HSV</a>
	 */
	public static float[] hslToSrgb(float... hsl) {
		float C = hsl[1] * (1 - abs(2 * hsl[2] - 1));
		float H_prime = fract(hsl[0]) * 6;
		float m = hsl[2] - C / 2;

		float r = clamp(abs(H_prime - 3) - 1, 0, 1) * C + m;
		float g = clamp(2 - abs(H_prime - 2), 0, 1) * C + m;
		float b = clamp(2 - abs(H_prime - 4), 0, 1) * C + m;
		return new float[] { r, g, b };
	}

	/**
	 * Convert HSL in the range 0-1 to HSV in the range 0-1.
	 *
	 * @param hsl float[3]
	 * @return hsv float[3]
	 */
	public static float[] hslToHsv(float... hsl) {
		float v = hsl[2] + hsl[1] * min(hsl[2], 1 - hsl[2]);
		return vec(hsl[0], abs(v) < EPS ? 0 : 2 * (1 - hsl[2] / v), v);
	}

	/**
	 * Convert HSV in the range 0-1 to HSL in the range 0-1.
	 *
	 * @param hsv float[3]
	 * @return hsl float[3]
	 */
	public static float[] hsvToHsl(float... hsv) {
		float l = hsv[2] * (1 - hsv[1] / 2);
		float divisor = min(l, 1 - l);
		return vec(hsv[0], abs(divisor) < EPS ? 0 : (hsv[2] - l) / divisor, l);
	}

	/**
	 * Convert sRGB in the range 0-1 from sRGB to HSV (also known as HSB) in the range 0-1.
	 *
	 * @param srgb float[3]
	 * @return hsv float[3]
	 * @link <a href="https://web.archive.org/web/20230619214343/https://en.wikipedia.org/wiki/HSL_and_HSV#Color_conversion_formulae">Wikipedia: HSL and HSV</a>
	 */
	public static float[] srgbToHsv(float... srgb) {
		return hslToHsv(srgbToHsl(srgb));
	}

	/**
	 * Convert HSV (also known as HSB) in the range 0-1 to sRGB in the range 0-1.
	 *
	 * @param hsv float[3]
	 * @return srgb float[3]
	 * @link <a href="https://web.archive.org/web/20230619214343/https://en.wikipedia.org/wiki/HSL_and_HSV#Color_conversion_formulae">Wikipedia: HSL and HSV</a>
	 */
	public static float[] hsvToSrgb(float... hsv) {
		return hslToSrgb(hsvToHsl(hsv));
	}

	// Convenience functions for converting different formats into linear RGB, sRGB or packed HSL

	/**
	 * Convert red, green and blue in the range 0-255 from sRGB to linear RGB in the range 0-1.
	 *
	 * @param r red color
	 * @param g green color
	 * @param b blue color
	 * @return float[3] linear rgb values from 0-1
	 */
	public static float[] rgb(float r, float g, float b) {
		return srgbToLinear(srgb(r, g, b));
	}

	/**
	 * Convert hex color from sRGB to linear RGB in the range 0-1.
	 *
	 * @param hex RGB hex color
	 * @return float[3] linear rgb values from 0-1
	 */
	public static float[] rgb(String hex) {
		return srgbToLinear(srgb(hex));
	}

	/**
	 * Convert sRGB color packed as an int to linear RGB in the range 0-1.
	 *
	 * @param srgb packed sRGB
	 * @return float[3] linear rgb values from 0-1
	 */
	public static float[] rgb(int srgb) {
		return srgbToLinear(srgb(srgb));
	}

	/**
	 * Convert Color instance from sRGB to linear RGB in the range 0-1.
	 *
	 * @param color sRGB Color instance
	 * @return float[3] linear RGB values from 0-1
	 */
	public static float[] rgb(Color color) {
		return srgbToLinear(srgb(color));
	}

	/**
	 * Convert red, green and blue in the range 0-255 from sRGB to sRGB in the range 0-1.
	 *
	 * @param r red color
	 * @param g green color
	 * @param b blue color
	 * @return float[3] non-linear sRGB values from 0-1
	 */
	public static float[] srgb(float r, float g, float b) {
		return vec(r / 255f, g / 255f, b / 255f);
	}

	/**
	 * Convert hex color from sRGB to sRGB in the range 0-1.
	 *
	 * @param hex RGB hex color
	 * @return float[3] non-linear sRGB values from 0-1
	 */
	public static float[] srgb(String hex) {
		return srgb(Color.decode(hex));
	}

	/**
	 * Convert Color instance from sRGB to sRGB in the range 0-1.
	 *
	 * @param color sRGB Color instance
	 * @return float[3] non-linear sRGB values from 0-1
	 */
	public static float[] srgb(Color color) {
		return srgb(color.getRed(), color.getGreen(), color.getBlue());
	}

	/**
	 * Convert sRGB color packed as an int to sRGB in the range 0-1.
	 *
	 * @param srgb packed sRGB
	 * @return float[3] non-linear sRGB values from 0-1
	 */
	public static float[] srgb(int srgb) {
		return new float[] {
			(srgb >> 16 & 0xFF) / (float) 0xFF,
			(srgb >> 8 & 0xFF) / (float) 0xFF,
			(srgb & 0xFF) / (float) 0xFF,
		};
	}

	/**
	 * Convert alpha and sRGB color packed in an int as ARGB to sRGB in the range 0-1.
	 *
	 * @param alphaSrgb packed sRGB with a preceding alpha channel
	 * @return float[4] non-linear sRGB and alpha in the range 0-1
	 */
	public static float[] srgba(int alphaSrgb) {
		return new float[] {
			(alphaSrgb >> 16 & 0xFF) / (float) 0xFF,
			(alphaSrgb >> 8 & 0xFF) / (float) 0xFF,
			(alphaSrgb & 0xFF) / (float) 0xFF,
			(alphaSrgb >> 24 & 0xFF) / (float) 0xFF
		};
	}

	/**
	 * Convert red, green and blue in the range 0-255 from sRGB to packed HSL.
	 *
	 * @param r red color
	 * @param g green color
	 * @param b blue color
	 * @return int packed HSL
	 */
	public static int hsl(float r, float g, float b) {
		return srgbToPackedHsl(srgb(r, g, b));
	}

	/**
	 * Convert hex color from sRGB to packed HSL.
	 *
	 * @param rgbHex RGB hex color
	 * @return int packed HSL
	 */
	public static int hsl(String rgbHex) {
		return srgbToPackedHsl(srgb(rgbHex));
	}

	/**
	 * Convert sRGB color packed as an int to packed HSL.
	 *
	 * @param packedSrgb RGB hex color
	 * @return int packed HSL
	 */
	public static int hsl(int packedSrgb) {
		return srgbToPackedHsl(srgb(packedSrgb));
	}

	// Integer packing and unpacking functions

	public static int packRawRgb(int... rgb) {
		return rgb[0] << 16 | rgb[1] << 8 | rgb[2];
	}

	public static int packSrgb(float... srgb) {
		return packRawRgb(ivec(round(multiply(saturate(srgb), 0xFF))));
	}

	public static int packRawHsl(int... hsl) {
		return hsl[0] << 10 | hsl[1] << 7 | hsl[2];
	}

	public static void unpackRawHsl(int[] out, int hsl) {
		// 6-bit hue | 3-bit saturation | 7-bit lightness
		out[0] = hsl >>> 10 & 0x3F;
		out[1] = hsl >>> 7 & 0x7;
		out[2] = hsl & 0x7F;
	}

	public static int[] unpackRawHsl(int hsl) {
		int[] out = new int[3];
		unpackRawHsl(out, hsl);
		return out;
	}

	public static int packHsl(float... hsl) {
		int H = clamp(round((hsl[0] - .0078125f) * (0x3F + 1)), 0, 0x3F);
		int S = clamp(round((hsl[1] - .0625f) * (0x7 + 1)), 0, 0x7);
		int L = clamp(round(hsl[2] * (0x7F + 1)), 0, 0x7F);
		return packRawHsl(H, S, L);
	}

	public static float[] unpackHsl(int hsl) {
		// 6-bit hue | 3-bit saturation | 7-bit lightness
		float H = (hsl >>> 10 & 0x3F) / (0x3F + 1f) + .0078125f;
		float S = (hsl >>> 7 & 0x7) / (0x7 + 1f) + .0625f;
		float L = (hsl & 0x7F) / (0x7F + 1f);
		return new float[] { H, S, L };
	}

	public static int srgbToPackedHsl(float[] srgb) {
		return packHsl(srgbToHsl(srgb));
	}

	public static float[] packedHslToSrgb(int packedHsl) {
		return hslToSrgb(unpackHsl(packedHsl));
	}

	public static int linearRgbToPackedHsl(float[] linearRgb) {
		return srgbToPackedHsl(linearToSrgb(linearRgb));
	}

	public static float[] packedHslToLinearRgb(int hsl) {
		return srgbToLinear(packedHslToSrgb(hsl));
	}

	public static String srgbToHex(float... srgb) {
		return String.format("#%06x", packSrgb(srgb));
	}

	public static String rgbToHex(float... linearRgb) {
		return srgbToHex(linearToSrgb(linearRgb));
	}

	@Slf4j
	public static class SrgbAdapter extends DelegateFloatAdapter<float[]> {
		@Override
		public float[] read(JsonReader in) throws IOException {
			var token = in.peek();
			if (token == JsonToken.STRING)
				return ColorUtils.srgb(in.nextString());

			if (token != JsonToken.BEGIN_ARRAY)
				throw new IOException("Expected hex color code or array of color channels at " + GsonUtils.location(in));

			in.beginArray();
			float[] rgba = { 0, 0, 0, 1 };
			int i = 0;
			while (in.hasNext() && in.peek() != JsonToken.END_ARRAY) {
				if (in.peek() == JsonToken.NULL) {
					log.warn("Skipping null value in color array at {}", GsonUtils.location(in));
					in.skipValue();
					continue;
				}

				if (in.peek() == JsonToken.NUMBER) {
					if (i > 3) {
						log.warn("Skipping extra elements in color array at {}", GsonUtils.location(in));
						break;
					}

					rgba[i++] = FLOAT_ADAPTER.read(in);
					continue;
				}

				throw new IOException("Unexpected type in color array: " + in.peek() + " at " + GsonUtils.location(in));
			}
			in.endArray();

			if (i < 3)
				throw new IOException("Too few elements in color array: " + i + " at " + GsonUtils.location(in));

			for (int j = 0; j < i; j++)
				rgba[j] /= 255;

			if (i == 4)
				return rgba;

			return slice(rgba, 0, 3);
		}

		@Override
		public void write(JsonWriter out, float[] src) throws IOException {
			if (src == null || src.length == 0) {
				out.nullValue();
				return;
			}

			if (src.length != 3 && src.length != 4)
				throw new IOException("The number of components must be 3 or 4 in a color array. Got " + Arrays.toString(src));

			float[] rgba = { 0, 0, 0, 1 };
			int[] rgbaInt = { 0, 0, 0, 255 };
			for (int i = 0; i < src.length; i++)
				rgba[i] = src[i] * 255;

			// See if it can fit in a hex color code
			boolean canfit = true;
			for (int i = 0; i < src.length; i++) {
				float f = rgba[i];
				rgbaInt[i] = round(f);
				if (abs(f - rgbaInt[i]) > EPS) {
					canfit = false;
					break;
				}
			}

			if (canfit) {
				// Serialize it as a hex color code
				if (src.length == 3) {
					out.value(String.format("#%02x%02x%02x", rgbaInt[0], rgbaInt[1], rgbaInt[2]));
				} else {
					out.value(String.format("#%02x%02x%02x%02x", rgbaInt[0], rgbaInt[1], rgbaInt[2], rgbaInt[3]));
				}
			} else {
				out.beginArray();
				for (int i = 0; i < src.length; i++)
					FLOAT_ADAPTER.write(out, rgba[i]);
				out.endArray();
			}
		}
	}

	@Slf4j
	public static class SrgbToLinearAdapter extends SrgbAdapter {
		@Override
		public float[] read(JsonReader in) throws IOException {
			return srgbToLinear(super.read(in));
		}

		@Override
		public void write(JsonWriter out, float[] src) throws IOException {
			super.write(out, linearToSrgb(src));
		}
	}

	public static class LinearAdapter extends DelegateFloatAdapter<Float> {
		@Override
		public Float read(JsonReader in) throws IOException {
			var value = FLOAT_ADAPTER.read(in);
			return value == null ? null : srgbToLinear(value);
		}

		@Override
		public void write(JsonWriter out, Float value) throws IOException {
			FLOAT_ADAPTER.write(out, value == null ? null : linearToSrgb(value));
		}
	}
}
