/* Source: https://www.shadertoy.com/view/fsXcz4
 *
 * Copyright(c) 2022 Björn Ottosson
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this softwareand associated documentation files(the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and /or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to do
 * so, subject to the following conditions :
 * The above copyright noticeand this permission notice shall be included in all
 * copies or substantial portions of the Software.
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package rs117.hd.utils;

import static rs117.hd.utils.ColorUtils.linearSrgbToLmsCbrt;
import static rs117.hd.utils.MathUtils.*;

public class ToneMappingUtils {
	// Java Implementation of GLSL from https://www.shadertoy.com/view/fsXcz4
	// https://community.acescentral.com/t/some-reflections-and-experiments/4237

	private static final float TONEMAP_SOFTNESS_SCALE = .2f;
	private static final float TONEMAP_EPSILON = 1e-6f;

	private static final float[][] CENTER_PURITY_MATRIX = {
		{ 2.26775149f, -1.43293879f, .1651873f },
		{ -.98535505f, 2.1260072f, -.14065215f },
		{ -.02501605f, -.26349465f, 1.2885107f }
	};

	// Rows projecting LMS onto chroma axes
	public static final float[] CHROMA_U;
	public static final float[] CHROMA_V;

	static {
		float[] r = linearSrgbToLmsCbrt(1, 0, 0);
		float[] g = linearSrgbToLmsCbrt(0, 1, 0);
		float[] b = linearSrgbToLmsCbrt(0, 0, 1);

		float[] u = divide(subtract(r, g), sqrt(2));
		float[] v = divide(subtract(add(r, g), multiply(b, 2)), sqrt(6));

		float det = sum(cross(u, v));
		CHROMA_U = divide(cross(v, vec3(1)), det);
		CHROMA_V = divide(cross(vec3(1), u), det);
	}

	public static float calculateC(float[] lms) {
		return length(dot(CHROMA_U, lms), dot(CHROMA_V, lms));
	}

	/**
	 * Returns { center, purity }
	 */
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

	/**
	 * Returns { S, T }
	 */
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
}
