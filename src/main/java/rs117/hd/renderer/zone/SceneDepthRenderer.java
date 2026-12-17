package rs117.hd.renderer.zone;

import java.util.Arrays;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.config.DynamicLights;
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
	private int[] sceneResolution;

	public void initialize() {
		playerDepthCmd.setFrameTimer(frameTimer);
	}

	public int getTexture() {
		return texDepth;
	}

	public boolean isRequired() {
		return plugin.configSsaoMode != SsaoMode.DISABLED ||
			   plugin.configTiledLighting && plugin.configDynamicLights != DynamicLights.NONE &&
			   plugin.configUseOIT && plugin.configSceneDepth;
	}

	public void render(RenderState renderState, SceneShaderProgram.Depth sceneDepthProgram) {
		final int[] sceneRes = plugin.sceneResolution;

		if (fboDepth == 0 || !Arrays.equals(sceneResolution, sceneRes)) {
			destroy();
			sceneResolution = sceneRes.clone();
			fboDepth = GLFrameBuffer.create(null);
			texDepth = createDepthStencilTarget(fboDepth, TEXTURE_UNIT_SCENE_DEPTH, sceneRes[0], sceneRes[1]);
			glBindFramebuffer(GL_FRAMEBUFFER, plugin.awtContext.getFramebuffer(false));
			checkGLErrors();
		}

		// Resolve the scene depth, then add players to it
		renderState.viewport.set(0, 0, sceneRes[0], sceneRes[1]);
		renderState.disable.set(GL_MULTISAMPLE);
		renderState.disable.set(GL_BLEND);
		renderState.disable.set(GL_DEPTH_TEST);
		renderState.framebuffer.set(GL_DRAW_FRAMEBUFFER, fboDepth);
		renderState.apply();
		glBindFramebuffer(GL_READ_FRAMEBUFFER, plugin.fboScene);
		glBlitFramebuffer(
			0, 0, sceneRes[0], sceneRes[1],
			0, 0, sceneRes[0], sceneRes[1],
			GL_DEPTH_BUFFER_BIT, GL_NEAREST
		);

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

		glActiveTexture(TEXTURE_UNIT_SCENE_DEPTH);
		glBindTexture(GL_TEXTURE_2D, texDepth);
	}

	public void destroy() {
		sceneResolution = null;
		fboDepth = GLFrameBuffer.delete(fboDepth);
		texDepth = GLTexture.delete(texDepth);
	}
}
