package rs117.hd.opengl;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.opengl.Utils.labelObject;

/**
 * Helpers for creating and destroying textures, optionally attached to a framebuffer.
 * Creating a texture leaves it bound to its target on the given texture unit.
 * Attaching a texture to a framebuffer leaves that framebuffer bound to {@link org.lwjgl.opengl.GL30C#GL_FRAMEBUFFER}.
 */
public final class GLTexture {
	private GLTexture() {}

	/**
	 * Generates a texture, binds it to the target on the given texture unit, and sets its filtering and wrapping.
	 * Image storage is left for the caller to allocate.
	 */
	public static int create(int target, int textureUnit, String label, int filter, int wrap) {
		int tex = glGenTextures();
		glActiveTexture(textureUnit);
		glBindTexture(target, tex);
		if (label != null)
			labelObject(GL_TEXTURE, tex, label);
		setSampling(target, filter, wrap);
		return tex;
	}

	/**
	 * Sets the same filter for minification and magnification, and the same wrap mode for the S and T axes, of the bound texture.
	 */
	public static void setSampling(int target, int filter, int wrap) {
		glTexParameteri(target, GL_TEXTURE_MIN_FILTER, filter);
		glTexParameteri(target, GL_TEXTURE_MAG_FILTER, filter);
		glTexParameteri(target, GL_TEXTURE_WRAP_S, wrap);
		glTexParameteri(target, GL_TEXTURE_WRAP_T, wrap);
	}

	public static void setBorderColor(int target, float r, float g, float b, float a) {
		glTexParameterfv(target, GL_TEXTURE_BORDER_COLOR, new float[] { r, g, b, a });
	}

	/**
	 * Deletes the texture if it exists.
	 *
	 * @return 0, for resetting the handle: {@code tex = delete(tex)}
	 */
	public static int delete(int tex) {
		if (tex != 0)
			glDeleteTextures(tex);
		return 0;
	}

	public static int create2D(
		int textureUnit, String label, int width, int height,
		int internalFormat, int format, int type, int filter, int wrap
	) {
		int tex = create(GL_TEXTURE_2D, textureUnit, label, filter, wrap);
		glTexImage2D(GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, 0);
		return tex;
	}

	public static int create2D(int textureUnit, int width, int height, int internalFormat, int format, int type) {
		return create2D(textureUnit, null, width, height, internalFormat, format, type, GL_NEAREST, GL_CLAMP_TO_EDGE);
	}

	public static int create2DArray(
		int textureUnit, String label, int width, int height, int layers,
		int internalFormat, int format, int type, int filter, int wrap
	) {
		int tex = create(GL_TEXTURE_2D_ARRAY, textureUnit, label, filter, wrap);
		glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, internalFormat, width, height, layers, 0, format, type, 0);
		return tex;
	}

	public static int create2DMultisample(int textureUnit, String label, int samples, int width, int height, int internalFormat) {
		int tex = glGenTextures();
		glActiveTexture(textureUnit);
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE, tex);
		if (label != null)
			labelObject(GL_TEXTURE, tex, label);
		glTexImage2DMultisample(GL_TEXTURE_2D_MULTISAMPLE, samples, internalFormat, width, height, true);
		return tex;
	}

	public static int create2DMultisampleArray(
		int textureUnit, String label, int samples, int width, int height, int layers, int internalFormat
	) {
		int tex = glGenTextures();
		glActiveTexture(textureUnit);
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE_ARRAY, tex);
		if (label != null)
			labelObject(GL_TEXTURE, tex, label);
		glTexImage3DMultisample(GL_TEXTURE_2D_MULTISAMPLE_ARRAY, samples, internalFormat, width, height, layers, true);
		return tex;
	}

	/**
	 * Creates a color texture and attaches it as the first color attachment of the framebuffer.
	 */
	public static int createColorTarget(int fbo, int textureUnit, int width, int height, int internalFormat, int format) {
		int tex = create2D(textureUnit, width, height, internalFormat, format, GL_UNSIGNED_BYTE);
		glBindFramebuffer(GL_FRAMEBUFFER, fbo);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
		return tex;
	}

	/**
	 * Creates a 32-bit float depth & 8-bit stencil texture and attaches it to a framebuffer without color attachments.
	 */
	public static int createDepthStencilTarget(int fbo, int textureUnit, int width, int height) {
		int tex = create2D(
			textureUnit, width, height,
			GL_DEPTH32F_STENCIL8, GL_DEPTH_STENCIL, GL_FLOAT_32_UNSIGNED_INT_24_8_REV
		);
		glBindFramebuffer(GL_FRAMEBUFFER, fbo);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_TEXTURE_2D, tex, 0);
		GLFrameBuffer.disableColor();
		GLFrameBuffer.checkComplete(fbo);
		return tex;
	}
}
