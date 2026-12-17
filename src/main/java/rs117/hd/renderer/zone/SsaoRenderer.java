package rs117.hd.renderer.zone;

import java.io.IOException;
import java.util.Arrays;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.config.SsaoMode;
import rs117.hd.opengl.GLFrameBuffer;
import rs117.hd.opengl.GLTexture;
import rs117.hd.opengl.shader.ShaderException;
import rs117.hd.opengl.shader.ShaderIncludes;
import rs117.hd.opengl.shader.SsaoShaderProgram;
import rs117.hd.utils.RenderState;

import static java.lang.Math.max;
import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_SSAO;
import static rs117.hd.opengl.GLTexture.createColorTarget;
import static rs117.hd.opengl.Utils.checkGLErrors;

/**
 * Owns the screen space ambient occlusion (HBAO) pass: the occlusion pass, and the depth-aware blur, along with their framebuffers and shader programs.
 */
@Slf4j
@Singleton
public class SsaoRenderer {
	@Inject
	private HdPlugin plugin;

	@Inject
	private SsaoShaderProgram occlusionProgram;

	@Inject
	private SsaoShaderProgram.Blur blurProgram;

	private int fboOcclusion;
	private int fboBlur;
	private int texOcclusion;
	private int texBlurred;
	private int[] sceneResolution;
	private SsaoMode resourcesMode;

	public void initializeShaders(ShaderIncludes includes) throws ShaderException, IOException {
		if (plugin.configSsaoMode != SsaoMode.DISABLED) {
			occlusionProgram.compile(includes);
			blurProgram.compile(includes);
		}
	}

	public void destroyShaders() {
		occlusionProgram.destroy();
		blurProgram.destroy();
	}

	public void render(RenderState renderState) {
		final int[] sceneRes = plugin.sceneResolution;
		final SsaoMode mode = plugin.configSsaoMode;
		final int divisor = max(1, mode.getResolutionDivisor());
		final int[] ssaoRes = { max(1, (sceneRes[0] + divisor - 1) / divisor), max(1, (sceneRes[1] + divisor - 1) / divisor) };

		if (fboOcclusion == 0 || resourcesMode != mode || !Arrays.equals(sceneResolution, sceneRes)) {
			destroy();
			sceneResolution = sceneRes.clone();
			resourcesMode = mode;
			fboOcclusion = GLFrameBuffer.create(null);
			fboBlur = GLFrameBuffer.create(null);
			// Occlusion and view depth at the SSAO resolution, then the blurred occlusion at scene resolution
			texOcclusion = createColorTarget(fboOcclusion, TEXTURE_UNIT_SSAO, ssaoRes[0], ssaoRes[1], GL_RG32F, GL_RG);
			texBlurred = createColorTarget(fboBlur, TEXTURE_UNIT_SSAO, sceneRes[0], sceneRes[1], GL_R8, GL_RED);
			glBindFramebuffer(GL_FRAMEBUFFER, plugin.awtContext.getFramebuffer(false));
			checkGLErrors();
		}

		renderState.viewport.set(0, 0, ssaoRes[0], ssaoRes[1]);
		renderState.disable.set(GL_MULTISAMPLE);
		renderState.disable.set(GL_BLEND);
		renderState.disable.set(GL_DEPTH_TEST);

		// The player draw commands change the bound VAO
		renderState.vao.setVao(plugin.vaoTri);
		renderState.drawBuffer.set(GL_COLOR_ATTACHMENT0);
		renderState.framebuffer.set(GL_FRAMEBUFFER, fboOcclusion);
		renderState.program.set(occlusionProgram);
		renderState.apply();
		glDrawArrays(GL_TRIANGLES, 0, 3);

		glActiveTexture(TEXTURE_UNIT_SSAO);
		glBindTexture(GL_TEXTURE_2D, texOcclusion);
		renderState.viewport.set(0, 0, sceneRes[0], sceneRes[1]);
		renderState.framebuffer.set(GL_FRAMEBUFFER, fboBlur);
		renderState.program.set(blurProgram);
		renderState.apply();
		glDrawArrays(GL_TRIANGLES, 0, 3);

		// Leave the blurred result bound for the scene shaders
		glBindTexture(GL_TEXTURE_2D, texBlurred);
	}

	public void destroy() {
		sceneResolution = null;
		resourcesMode = null;

		fboOcclusion = GLFrameBuffer.delete(fboOcclusion);
		fboBlur = GLFrameBuffer.delete(fboBlur);
		texOcclusion = GLTexture.delete(texOcclusion);
		texBlurred = GLTexture.delete(texBlurred);
	}
}
