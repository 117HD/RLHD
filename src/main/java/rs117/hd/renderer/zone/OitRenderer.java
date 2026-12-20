package rs117.hd.renderer.zone;

import java.io.IOException;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.opengl.GLFrameBuffer;
import rs117.hd.opengl.GLTexture;
import rs117.hd.opengl.shader.OITCompositeShaderProgram;
import rs117.hd.opengl.shader.OITPrePassShaderProgram;
import rs117.hd.opengl.shader.OitDepthMergeShaderProgram;
import rs117.hd.opengl.shader.SceneShaderProgram;
import rs117.hd.opengl.shader.ShaderException;
import rs117.hd.opengl.shader.ShaderIncludes;
import rs117.hd.overlays.FrameTimer;
import rs117.hd.overlays.Timer;
import rs117.hd.utils.CommandBuffer;
import rs117.hd.utils.RenderState;

import static org.lwjgl.opengl.ARBSampleShading.GL_SAMPLE_SHADING_ARB;
import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.SUPPORTS_INDIRECT_DRAW;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_COUNT;
import static rs117.hd.opengl.Utils.checkGLErrors;

/**
 * Owns the layered Weighted Blended Order Independent Transparency (WBOIT) pipeline: the
 * prepass, the accumulation pass, and the resolve/composite pass, along with the framebuffers
 * and shader programs they use. Kept separate from {@link ZoneRenderer} so the OIT render
 * path can be reasoned about (and disabled) in isolation.
 */
@Slf4j
@Singleton
public class OitRenderer {
	private static final float[] CLEAR_LAYER_DEPTH = { 1e6f, 0f, 0f, 0f };
	private static final float[] CLEAR_COVERAGE = { 1f, 0f, 0f, 0f };
	private static final float[] CLEAR_BIN = { 0f, 0f, 0f, 0f };

	public static final int BIN_COUNT = 4;

	public static final int TEXTURE_UNIT_FIRST_LAYER = GL_TEXTURE0 + TEXTURE_UNIT_COUNT++;
	public static final int TEXTURE_UNIT_COLOR_ACCUM = GL_TEXTURE0 + TEXTURE_UNIT_COUNT++;
	public static final int TEXTURE_UNIT_NET_COVERAGE = GL_TEXTURE0 + TEXTURE_UNIT_COUNT++;

	@Inject
	private HdPlugin plugin;

	@Inject
	private FrameTimer frameTimer;

	@Inject
	private ZoneRenderer renderer;

	@Inject
	private SceneShaderProgram.TransparentOIT sceneTransparentOITProgram;

	@Inject
	private SceneShaderProgram.TransparentOIT.Water sceneTransparentOITWaterProgram;

	@Inject
	private SceneShaderProgram.AlphaDiscard sceneAlphaDiscardProgram;

	@Inject
	private SceneShaderProgram.AlphaDiscardMSAA sceneAlphaDiscardMSAAProgram;

	@Inject
	private OITPrePassShaderProgram prePassProgram;

	@Inject
	private OITPrePassShaderProgram.Water prePassWaterProgram;

	@Inject
	private OITCompositeShaderProgram compositeProgram;

	@Inject
	private OITCompositeShaderProgram.SampleShading compositeSampleShadingProgram;

	@Inject
	private OitDepthMergeShaderProgram depthMergeProgram;

	public final CommandBuffer alphaDiscardCmd = new CommandBuffer("AlphaDiscard");
	public final CommandBuffer transparentCmd = new CommandBuffer("Transparent");
	public final CommandBuffer waterCmd = new CommandBuffer("Water");

	private int samples;
	private int width;
	private int height;
	private int fbo;

	private int colorAccumArrayTex;
	private int colorAccumArrayMSTex;

	private int firstLayerDepthFBO;
	private int firstLayerDepthTex;
	private int layerDepthMSTex;

	private int netCoverageTex;
	private int netCoverageMSTex;

	public void initialize() {
		alphaDiscardCmd.setFrameTimer(frameTimer);
		transparentCmd.setFrameTimer(frameTimer);
		waterCmd.setFrameTimer(frameTimer);
	}

	public void initializeShaders(ShaderIncludes includes) throws ShaderException, IOException {
		sceneTransparentOITProgram.compile(includes);
		sceneTransparentOITWaterProgram.compile(includes);
		sceneAlphaDiscardProgram.compile(includes);
		sceneAlphaDiscardMSAAProgram.compile(includes);

		prePassProgram.compile(includes);
		prePassWaterProgram.compile(includes);
		compositeProgram.compile(includes);
		compositeSampleShadingProgram.compile(includes);
		depthMergeProgram.compile(includes);
	}

	public void destroyShaders() {
		sceneTransparentOITProgram.destroy();
		sceneTransparentOITWaterProgram.destroy();
		sceneAlphaDiscardProgram.destroy();
		sceneAlphaDiscardMSAAProgram.destroy();

		prePassProgram.destroy();
		prePassWaterProgram.destroy();
		compositeProgram.destroy();
		compositeSampleShadingProgram.destroy();
		depthMergeProgram.destroy();
	}

	/**
	 * Recreates the OIT framebuffers and textures if they are missing or the resolution or
	 * sample count changed. Call once per frame before {@link #depthPass}.
	 */
	public void updateFBO(boolean force) {
		int newSamples = Math.max(1, plugin.msaaSamples);
		if (!force
			&& fbo != 0
			&& samples == newSamples
			&& width == plugin.sceneResolution[0]
			&& height == plugin.sceneResolution[1])
			return;

		destroyFBO();

		samples = newSamples;
		width = plugin.sceneResolution[0];
		height = plugin.sceneResolution[1];

		int oitDepthTexture = plugin.getTexSceneDepth();
		int oitDepthTextureTarget = samples > 1 ? GL_TEXTURE_2D_MULTISAMPLE : GL_TEXTURE_2D;

		fbo = GLFrameBuffer.create("Transparent FBO");

		if (samples == 1) {
			colorAccumArrayTex = GLTexture.create2DArray(
				TEXTURE_UNIT_COLOR_ACCUM, "OIT Color Accumulation", width, height, BIN_COUNT,
				GL_RGBA16F, GL_RGBA, GL_HALF_FLOAT, GL_LINEAR, GL_CLAMP_TO_EDGE
			);
		} else {
			colorAccumArrayMSTex = GLTexture.create2DMultisampleArray(
				TEXTURE_UNIT_COLOR_ACCUM, "OIT Color Accumulation MS", samples, width, height, BIN_COUNT, GL_RGBA16F
			);
		}
		int[] accumDrawBuffers = new int[BIN_COUNT];
		for (int k = 0; k < BIN_COUNT; k++) {
			accumDrawBuffers[k] = GL_COLOR_ATTACHMENT0 + k;
			glFramebufferTextureLayer(GL_FRAMEBUFFER, accumDrawBuffers[k], samples > 1 ? colorAccumArrayMSTex : colorAccumArrayTex, 0, k);
		}
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, oitDepthTextureTarget, oitDepthTexture, 0);
		glDrawBuffers(accumDrawBuffers);
		GLFrameBuffer.checkComplete(fbo);

		firstLayerDepthFBO = GLFrameBuffer.create("OIT Depth Layers FBO");

		firstLayerDepthTex = GLTexture.create2D(
			TEXTURE_UNIT_FIRST_LAYER, "OIT First Layer Depth", width, height,
			GL_RG32F, GL_RG, GL_FLOAT, GL_NEAREST, GL_CLAMP_TO_EDGE
		);

		if (samples == 1) {
			netCoverageTex = GLTexture.create2D(
				TEXTURE_UNIT_NET_COVERAGE, "OIT Net Coverage", width, height,
				GL_R16F, GL_RED, GL_HALF_FLOAT, GL_NEAREST, GL_CLAMP_TO_EDGE
			);
		} else {
			netCoverageMSTex = GLTexture.create2DMultisample(
				TEXTURE_UNIT_NET_COVERAGE, "OIT Net Coverage MS", samples, width, height, GL_R16F
			);
		}

		if (samples > 1) {
			layerDepthMSTex = GLTexture.create2DMultisample(
				TEXTURE_UNIT_FIRST_LAYER, "OIT Layer Depth MS", samples, width, height, GL_RG32F
			);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D_MULTISAMPLE, layerDepthMSTex, 0);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D_MULTISAMPLE, netCoverageMSTex, 0);
		} else {
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, firstLayerDepthTex, 0);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, netCoverageTex, 0);
		}
		// Use a valid depth attachment while creating the FBO. depthPass replaces it with
		// the player-inclusive scene depth texture before drawing.
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, oitDepthTextureTarget, oitDepthTexture, 0);
		glDrawBuffers(new int[] { GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1 });
		GLFrameBuffer.checkComplete(firstLayerDepthFBO);

		glActiveTexture(GL_TEXTURE0);
		glBindTexture(GL_TEXTURE_2D, 0);
		glBindTexture(GL_TEXTURE_2D_ARRAY, 0);
		glBindFramebuffer(GL_FRAMEBUFFER, 0);

		checkGLErrors();
	}

	public void destroyFBO() {
		fbo = GLFrameBuffer.delete(fbo);
		width = 0;
		height = 0;

		colorAccumArrayTex = GLTexture.delete(colorAccumArrayTex);

		colorAccumArrayMSTex = GLTexture.delete(colorAccumArrayMSTex);

		firstLayerDepthFBO = GLFrameBuffer.delete(firstLayerDepthFBO);
		firstLayerDepthTex = GLTexture.delete(firstLayerDepthTex);

		layerDepthMSTex = GLTexture.delete(layerDepthMSTex);

		netCoverageTex = GLTexture.delete(netCoverageTex);

		netCoverageMSTex = GLTexture.delete(netCoverageMSTex);
	}

	public void preSceneDraw(WorldViewContext context, boolean isTopLevel) {
		if(!isTopLevel)
			return;

		alphaDiscardCmd.reset();
		transparentCmd.reset();
		waterCmd.reset();
	}

	public int getFirstLayerDepthTexture() {
		return firstLayerDepthTex;
	}

	private void alphaDiscardPass(RenderState renderState) {
		if (alphaDiscardCmd.isEmpty())
			return;

		frameTimer.begin(Timer.DRAW_ALPHA_DISCARD);
		frameTimer.begin(Timer.RENDER_ALPHA_DISCARD);

		renderState.framebuffer.set(GL_FRAMEBUFFER, plugin.fboScene);
		renderState.toggle(GL_MULTISAMPLE, plugin.msaaSamples > 1);
		boolean useAlphaToCoverage = samples > 1;
		renderState.toggle(GL_SAMPLE_ALPHA_TO_COVERAGE, useAlphaToCoverage);
		renderState.program.set(useAlphaToCoverage ? sceneAlphaDiscardMSAAProgram : sceneAlphaDiscardProgram);
		renderState.enable.set(GL_DEPTH_TEST);
		renderState.enable.set(GL_CULL_FACE);
		renderState.disable.set(GL_BLEND);

		renderState.depthFunc.set(GL_GEQUAL);
		renderState.depthMask.set(plugin.configSceneDepth);

		alphaDiscardCmd.execute(renderState);

		renderState.disable.set(GL_SAMPLE_ALPHA_TO_COVERAGE);
		renderState.depthMask.set(false);
		renderState.disable.set(GL_DEPTH_TEST);
		renderState.apply();

		frameTimer.end(Timer.RENDER_ALPHA_DISCARD);
		frameTimer.end(Timer.DRAW_ALPHA_DISCARD);

		checkGLErrors();
	}

	public void alphaDiscardDepthPass(RenderState renderState) {
		alphaDiscardDepthPass(renderState, plugin.fboScene, plugin.msaaSamples > 1);
	}

	public void alphaDiscardDepthPass(RenderState renderState, int framebuffer) {
		alphaDiscardDepthPass(renderState, framebuffer, false);
	}

	public void alphaDiscardDepthPass(RenderState renderState, int framebuffer, boolean multisample) {
		if (alphaDiscardCmd.isEmpty())
			return;

		renderState.framebuffer.set(GL_FRAMEBUFFER, framebuffer);
		renderState.toggle(GL_MULTISAMPLE, multisample);
		renderState.toggle(GL_SAMPLE_ALPHA_TO_COVERAGE, multisample);
		renderState.program.set(multisample ? sceneAlphaDiscardMSAAProgram : sceneAlphaDiscardProgram);

		alphaDiscardCmd.execute(renderState);

		renderState.disable.set(GL_SAMPLE_ALPHA_TO_COVERAGE);
		renderState.apply();
	}

	public void depthPass(RenderState renderState, int sceneDepthTexture) {
		if (transparentCmd.isEmpty() && waterCmd.isEmpty())
			return;

		frameTimer.begin(Timer.DRAW_ALPHA_PRE_PASS);
		frameTimer.begin(Timer.RENDER_ALPHA_PREPASS);

		renderState.framebuffer.set(GL_FRAMEBUFFER, firstLayerDepthFBO);
		renderState.toggle(GL_MULTISAMPLE, samples > 1);
		renderState.toggle(GL_SAMPLE_SHADING_ARB, samples > 1);
		if (samples > 1)
			renderState.sampleShading.set(1.0f);
		renderState.program.set(prePassProgram);
		renderState.viewport.set(0, 0, width, height);
		if(SUPPORTS_INDIRECT_DRAW)
			renderState.ido.set(renderer.indirectDrawCmds.id);
		renderState.enable.set(GL_DEPTH_TEST);
		renderState.enable.set(GL_CULL_FACE);
		renderState.depthFunc.set(GL_GEQUAL);
		renderState.depthMask.set(false);
		// Do not let unrelated scene stencil state affect the prepass.
		renderState.apply();
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT,
			samples > 1 ? GL_TEXTURE_2D_MULTISAMPLE : GL_TEXTURE_2D, sceneDepthTexture, 0);
		if (samples > 1)
			glClearBufferfv(GL_COLOR, 0, CLEAR_LAYER_DEPTH);

		renderState.enable.set(GL_BLEND);
		renderState.blendEquationi.set(0, GL_MIN);
		renderState.blendFunci.set(0, GL_ONE, GL_ONE, GL_ONE, GL_ONE);
		renderState.blendEquationi.set(1, GL_FUNC_ADD);
		renderState.blendFunci.set(1, GL_ZERO, GL_ONE_MINUS_SRC_COLOR, GL_ZERO, GL_ONE_MINUS_SRC_COLOR);
		renderState.apply();

		transparentCmd.execute(renderState);

		if (!waterCmd.isEmpty()) {
			renderState.program.set(prePassWaterProgram);
			renderState.apply();
			waterCmd.execute(renderState);
		}

		// Reset Additive Blend Mode
		renderState.blendEquationi.set(0, GL_FUNC_ADD);
		renderState.blendFunci.set(0, GL_ONE, GL_ONE, GL_ONE, GL_ONE);
		renderState.blendEquationi.set(1, GL_FUNC_ADD);
		renderState.blendFunci.set(1, GL_ONE, GL_ONE, GL_ONE, GL_ONE);
		renderState.disable.set(GL_BLEND);
		renderState.disable.set(GL_SAMPLE_SHADING_ARB);

		if (samples > 1)
			depthMergeProgram.merge(
				renderState, plugin.vaoTri,
				TEXTURE_UNIT_FIRST_LAYER, layerDepthMSTex,
				firstLayerDepthTex
			);

		glActiveTexture(HdPlugin.TEXTURE_UNIT_UI);
		glBindTexture(GL_TEXTURE_2D, 0);

		renderState.disable.set(GL_DEPTH_TEST);

		frameTimer.end(Timer.RENDER_ALPHA_PREPASS);
		frameTimer.end(Timer.DRAW_ALPHA_PRE_PASS);

		checkGLErrors();
	}

	public void clearDepthPassBuffers() {
		int previousDrawFramebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, firstLayerDepthFBO);
		glClearBufferfv(GL_COLOR, 0, CLEAR_LAYER_DEPTH);
		glClearBufferfv(GL_COLOR, 1, CLEAR_COVERAGE);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
	}

	public void render( RenderState renderState) {
		alphaDiscardPass(renderState);

		if (!transparentCmd.isEmpty() || !waterCmd.isEmpty()) {
			final boolean sampleShading = samples > 1;
			frameTimer.begin(Timer.DRAW_ALPHA);
			frameTimer.begin(Timer.RENDER_ALPHA);
			renderState.program.set(sceneTransparentOITProgram);

			glActiveTexture(TEXTURE_UNIT_FIRST_LAYER);
			glBindTexture(GL_TEXTURE_2D, firstLayerDepthTex);

			renderState.depthMask.set(false);
			renderState.enable.set(GL_BLEND);
			renderState.blendFunc.set(GL_ONE, GL_ONE, GL_ONE, GL_ONE);
			renderState.blendEquation.set(GL_FUNC_ADD);

			renderState.framebuffer.set(GL_FRAMEBUFFER, fbo);
			renderState.toggle(GL_MULTISAMPLE, samples > 1);
			renderState.toggle(GL_SAMPLE_SHADING_ARB, samples > 1);
			if (samples > 1)
				renderState.sampleShading.set(1.0f);
			renderState.apply();
			for (int k = 0; k < BIN_COUNT; k++)
				glClearBufferfv(GL_COLOR, k, CLEAR_BIN);

			renderState.enable.set(GL_DEPTH_TEST);
			renderState.enable.set(GL_CULL_FACE);
			renderState.depthFunc.set(GL_GEQUAL);
			renderState.depthMask.set(false);

			transparentCmd.execute(renderState);

			if (!waterCmd.isEmpty()) {
				renderState.program.set(sceneTransparentOITWaterProgram);
				renderState.apply();
				waterCmd.execute(renderState);
			}

			// The fullscreen composite must not overwrite the scene depth buffer.
			renderState.depthMask.set(false);
			frameTimer.end(Timer.RENDER_ALPHA);
			frameTimer.end(Timer.DRAW_ALPHA);

			frameTimer.begin(Timer.DRAW_ALPHA_COMPOSITE);
			frameTimer.begin(Timer.RENDER_ALPHA_COMPOSITE);

			renderState.program.set(sampleShading ? compositeSampleShadingProgram : compositeProgram);
			renderState.depthFunc.set(GL_ALWAYS);
			renderState.enable.set(GL_BLEND);
			renderState.blendFunc.set(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);

			glActiveTexture(TEXTURE_UNIT_NET_COVERAGE);
			glBindTexture(sampleShading ? GL_TEXTURE_2D_MULTISAMPLE : GL_TEXTURE_2D, sampleShading ? netCoverageMSTex : netCoverageTex);

			glActiveTexture(TEXTURE_UNIT_COLOR_ACCUM);
			glBindTexture(
				sampleShading ? GL_TEXTURE_2D_MULTISAMPLE_ARRAY : GL_TEXTURE_2D_ARRAY,
				sampleShading ? colorAccumArrayMSTex : colorAccumArrayTex
			);

			renderState.framebuffer.set(GL_FRAMEBUFFER, plugin.fboScene);
			renderState.toggle(GL_MULTISAMPLE, plugin.msaaSamples > 1);
			renderState.toggle(GL_SAMPLE_SHADING_ARB, sampleShading);
			renderState.vao.setVao(plugin.vaoTri);
			renderState.apply();

			if (sampleShading) {
				renderState.sampleShading.set(1.0f);
				renderState.apply();
			}

			glDrawArrays(GL_TRIANGLES, 0, 3);

			frameTimer.end(Timer.RENDER_ALPHA_COMPOSITE);
			frameTimer.end(Timer.DRAW_ALPHA_COMPOSITE);
		}

		renderState.disable.set(GL_SAMPLE_SHADING_ARB);
		renderState.disable.set(GL_BLEND);
		renderState.disable.set(GL_DEPTH_TEST);
		renderState.disable.set(GL_CULL_FACE);
		renderState.depthFunc.set(GL_GEQUAL);
		renderState.depthMask.set(true);
		renderState.blendFunc.set(GL_ONE, GL_ZERO, GL_ONE, GL_ZERO);
		renderState.blendEquation.set(GL_FUNC_ADD);
		renderState.apply();
		frameTimer.end(Timer.DRAW_ALPHA);

		checkGLErrors();
	}
}
