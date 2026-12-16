package rs117.hd.opengl;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.opengl.Utils.checkFramebufferComplete;

/**
 * Helpers for creating 2D textures, optionally attached to a framebuffer.
 * All textures use nearest filtering and clamp to edge. The texture is left bound to the given texture unit,
 * and the framebuffer is left bound to {@link org.lwjgl.opengl.GL30C#GL_FRAMEBUFFER} when attaching.
 */
public final class GLTexture {
	private GLTexture() {}

	public static int create2D(int textureUnit, int width, int height, int internalFormat, int format, int type) {
		int tex = glGenTextures();
		glActiveTexture(textureUnit);
		glBindTexture(GL_TEXTURE_2D, tex);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
		glTexImage2D(GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, 0);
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
		// No color attachment, so the default draw buffer would make the framebuffer incomplete
		glDrawBuffer(GL_NONE);
		glReadBuffer(GL_NONE);
		checkFramebufferComplete(fbo);
		return tex;
	}
}
