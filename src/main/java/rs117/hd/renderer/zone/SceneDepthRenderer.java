package rs117.hd.renderer.zone;

import java.util.Arrays;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.config.SsaoMode;
import rs117.hd.opengl.GLFrameBuffer;
import rs117.hd.opengl.GLTexture;
import rs117.hd.opengl.shader.SceneShaderProgram;
import rs117.hd.overlays.FrameTimer;
import rs117.hd.utils.CommandBuffer;
import rs117.hd.utils.RenderState;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_SCENE_DEPTH;
import static rs117.hd.opengl.GLTexture.createDepthStencilTarget;
import static rs117.hd.opengl.Utils.checkGLErrors;

/**
 * Owns a single-sample copy of the scene depth which also includes players. Players are not part of the depth prepass,
 * so this is what screen space effects, such as SSAO and tiled lighting, sample to take players into account.
 */
@Slf4j
@Singleton
public class SceneDepthRenderer {
	@Inject
	private HdPlugin plugin;

	@Inject
	private FrameTimer frameTimer;

	public final CommandBuffer playerDepthCmd = new CommandBuffer("PlayerDepth");

	private int fboDepth;
	private int texDepth;
	private int fboDepthMS;
	private int texDepthMS;
	private int depthSamples;
	private int[] sceneResolution;

	public void initialize() {
		playerDepthCmd.setFrameTimer(frameTimer);
	}

	public int getTexture() {
		return texDepth;
	}

	public int getDepthTextureForOit() {
		return depthSamples > 1 ? texDepthMS : texDepth;
	}

	public boolean isRequired() {
		return plugin.configSsaoMode != SsaoMode.DISABLED || plugin.configUseOIT;
	}

	public void render(RenderState renderState, SceneShaderProgram.Depth sceneDepthProgram,
		CommandBuffer sceneDepthCmd, OitRenderer oitRenderer) {
		final int[] sceneRes = plugin.sceneResolution;
		final int samples = Math.max(1, plugin.msaaSamples);

		if (fboDepth == 0 || !Arrays.equals(sceneResolution, sceneRes) || depthSamples != samples) {
			destroy();
			sceneResolution = sceneRes.clone();
			depthSamples = samples;
			fboDepth = GLFrameBuffer.create(null);
			texDepth = createDepthStencilTarget(fboDepth, TEXTURE_UNIT_SCENE_DEPTH, sceneRes[0], sceneRes[1]);
			if (samples > 1) {
				fboDepthMS = GLFrameBuffer.create(null);
				texDepthMS = GLTexture.create2DMultisample(
					TEXTURE_UNIT_SCENE_DEPTH, "Scene Depth With Players MS", samples, sceneRes[0], sceneRes[1], GL_DEPTH32F_STENCIL8
				);
				glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_TEXTURE_2D_MULTISAMPLE, texDepthMS, 0);
				GLFrameBuffer.disableColor();
				GLFrameBuffer.checkComplete(fboDepthMS);
			}
			glBindFramebuffer(GL_FRAMEBUFFER, plugin.awtContext.getFramebuffer(false));
			checkGLErrors();
		}

		// Draw into a sample-matched depth target for OIT, then resolve it for screen-space effects.
		int targetFbo = samples > 1 ? fboDepthMS : fboDepth;
		renderState.viewport.set(0, 0, sceneRes[0], sceneRes[1]);
		renderState.toggle(GL_MULTISAMPLE, samples > 1);
		renderState.disable.set(GL_BLEND);
		renderState.framebuffer.set(GL_DRAW_FRAMEBUFFER, targetFbo);
		renderState.apply();
		if (plugin.configSceneDepth) {
			renderState.disable.set(GL_DEPTH_TEST);
			renderState.apply();
			glBindFramebuffer(GL_READ_FRAMEBUFFER, plugin.fboScene);
			glBlitFramebuffer(
				0, 0, sceneRes[0], sceneRes[1],
				0, 0, sceneRes[0], sceneRes[1],
				GL_DEPTH_BUFFER_BIT, GL_NEAREST
			);
		} else {
			// OIT needs an occlusion depth source even when the optional depth prepass is off.
			renderState.enable.set(GL_DEPTH_TEST);
			renderState.enable.set(GL_CULL_FACE);
			renderState.depthFunc.set(GL_GREATER);
			renderState.depthMask.set(true);
			renderState.stencilMask.set(0xFF);
			renderState.colorMask.set(false, false, false, false);
			renderState.program.set(sceneDepthProgram);
			renderState.apply();
			glClearDepth(0);
			glClear(GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
			sceneDepthCmd.execute(renderState);
			oitRenderer.alphaDiscardDepthPass(renderState, targetFbo, samples > 1);
			renderState.colorMask.set(true, true, true, true);
		}

		if (!playerDepthCmd.isEmpty()) {
			renderState.enable.set(GL_CULL_FACE);
			renderState.enable.set(GL_DEPTH_TEST);
			renderState.depthFunc.set(GL_GREATER);
			renderState.depthMask.set(true);
			renderState.colorMask.set(false, false, false, false);
			renderState.program.set(sceneDepthProgram);
			renderState.apply();
			playerDepthCmd.execute(renderState);

			renderState.colorMask.set(true, true, true, true);
			renderState.disable.set(GL_CULL_FACE);
			renderState.disable.set(GL_DEPTH_TEST);
		}

		if (samples > 1) {
			renderState.disable.set(GL_MULTISAMPLE);
			renderState.disable.set(GL_DEPTH_TEST);
			renderState.framebuffer.set(GL_DRAW_FRAMEBUFFER, fboDepth);
			renderState.apply();
			glBindFramebuffer(GL_READ_FRAMEBUFFER, fboDepthMS);
			glBlitFramebuffer(0, 0, sceneRes[0], sceneRes[1], 0, 0, sceneRes[0], sceneRes[1], GL_DEPTH_BUFFER_BIT, GL_NEAREST);
		}

		renderState.depthMask.set(false);
		renderState.colorMask.set(true, true, true, true);
		renderState.disable.set(GL_CULL_FACE);
		renderState.disable.set(GL_DEPTH_TEST);
		renderState.apply();

		glActiveTexture(TEXTURE_UNIT_SCENE_DEPTH);
		glBindTexture(GL_TEXTURE_2D, texDepth);
	}

	public void destroy() {
		sceneResolution = null;
		depthSamples = 0;
		fboDepth = GLFrameBuffer.delete(fboDepth);
		texDepth = GLTexture.delete(texDepth);
		fboDepthMS = GLFrameBuffer.delete(fboDepthMS);
		texDepthMS = GLTexture.delete(texDepthMS);
	}
}
