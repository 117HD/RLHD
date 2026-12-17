package rs117.hd.opengl;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.opengl.Utils.labelObject;

/**
 * Helpers for creating, configuring and destroying framebuffers.
 * All attach and configure functions operate on the framebuffer currently bound to
 * {@link org.lwjgl.opengl.GL30C#GL_FRAMEBUFFER}, which {@link #create} leaves bound.
 */
public final class GLFrameBuffer {
	private GLFrameBuffer() {}

	/**
	 * Generates a framebuffer and binds it.
	 */
	public static int create(String label) {
		int fbo = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, fbo);
		if (label != null)
			labelObject(GL_FRAMEBUFFER, fbo, label);
		return fbo;
	}

	/**
	 * For framebuffers without color attachments, since the default draw buffer would make them incomplete.
	 */
	public static void disableColor() {
		glDrawBuffer(GL_NONE);
		glReadBuffer(GL_NONE);
	}

	/**
	 * Throws if the currently bound framebuffer is incomplete.
	 */
	public static void checkComplete(int fbo) {
		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		if (status != GL_FRAMEBUFFER_COMPLETE)
			throw new IllegalStateException("Framebuffer " + fbo + " is incomplete: 0x" + Integer.toHexString(status));
	}

	/**
	 * Deletes the framebuffer if it exists.
	 *
	 * @return 0, for resetting the handle: {@code fbo = delete(fbo)}
	 */
	public static int delete(int fbo) {
		if (fbo != 0)
			glDeleteFramebuffers(fbo);
		return 0;
	}

	public static int deleteRenderbuffer(int rbo) {
		if (rbo != 0)
			glDeleteRenderbuffers(rbo);
		return 0;
	}
}
