package rs117.hd.renderer.zone;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Arrays;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.*;
import org.lwjgl.BufferUtils;
import rs117.hd.HdPlugin;
import rs117.hd.opengl.shader.DisplacementCombineShaderProgram;
import rs117.hd.opengl.shader.DisplacementShaderProgram;
import rs117.hd.opengl.shader.ShaderException;
import rs117.hd.opengl.shader.ShaderIncludes;
import rs117.hd.opengl.uniforms.UBODisplacement;
import rs117.hd.overlays.FrameTimer;
import rs117.hd.scene.DisplacementManager;
import rs117.hd.utils.RenderState;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.checkGLErrors;
import static rs117.hd.overlays.Timer.RENDER_DISPLACEMENT;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_CURRENT;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_MAP;
import static rs117.hd.scene.DisplacementManager.DISPLACEMENT_MAP_RESOLUTION;
import static rs117.hd.scene.DisplacementManager.DISPLACEMENT_MAP_SIZE;
import static rs117.hd.scene.DisplacementManager.MAX_DISPLACEMENT_MAP_COUNT;
import static rs117.hd.utils.MathUtils.*;

@Singleton
public class DisplacementPass {
	private static final float FADE_SPEED = 1.5f; // Decay rate per second
	private static final float MAX_FADE_DELTA = 1 / 20f; // Avoids wiping the map after a long frame

	@Inject
	private Client client;

	@Inject
	private HdPlugin plugin;

	@Inject
	private FrameTimer frameTimer;

	@Inject
	private DisplacementManager displacementManager;

	@Inject
	private UBODisplacement uboDisplacement;

	@Inject
	private DisplacementShaderProgram displacementProgram;

	@Inject
	private DisplacementCombineShaderProgram combineProgram;

	// Textures 0 and 1 ping-pong as the history, and CURRENT holds the displacers drawn this frame
	private static final int CURRENT = 2;
	private final int[] fbo = new int[3];
	private final int[] tex = new int[3];
	private int history;
	private boolean resetHistory;
	private int vao;
	private int vbo;
	private int displacerCount;
	private int shiftX, shiftZ;
	private float originX, originZ;
	private final FloatBuffer instances = BufferUtils.createFloatBuffer(MAX_DISPLACEMENT_MAP_COUNT * 4);

	public void initializeShaders(ShaderIncludes includes) throws ShaderException, IOException {
		displacementProgram.compile(includes);
		combineProgram.compile(includes);
	}

	public void destroyShaders() {
		displacementProgram.destroy();
		combineProgram.destroy();
	}

	public void initialize() {
		glGenFramebuffers(fbo);
		glGenTextures(tex);
		for (int i = 0; i < tex.length; i++) {
			glActiveTexture(i == CURRENT ? TEXTURE_UNIT_DISPLACEMENT_CURRENT : TEXTURE_UNIT_DISPLACEMENT_MAP);
			glBindTexture(GL_TEXTURE_2D, tex[i]);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
			glTexImage2D(
				GL_TEXTURE_2D, 0, GL_RGBA16F, DISPLACEMENT_MAP_RESOLUTION, DISPLACEMENT_MAP_RESOLUTION,
				0, GL_RGBA, GL_FLOAT, 0
			);
			glBindFramebuffer(GL_FRAMEBUFFER, fbo[i]);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[i], 0);
			glClearBufferfv(GL_COLOR, 0, new float[4]);
		}
		history = 0;
		resetHistory();
		glActiveTexture(TEXTURE_UNIT_DISPLACEMENT_MAP);
		glBindTexture(GL_TEXTURE_2D, tex[history]);

		// One instance per displacer, rendered as a quad generated from gl_VertexID
		vao = glGenVertexArrays();
		vbo = glGenBuffers();
		glBindVertexArray(vao);
		glBindBuffer(GL_ARRAY_BUFFER, vbo);
		glBufferData(GL_ARRAY_BUFFER, MAX_DISPLACEMENT_MAP_COUNT * 4L * Float.BYTES, GL_STREAM_DRAW);
		glVertexAttribPointer(0, 4, GL_FLOAT, false, 4 * Float.BYTES, 0);
		glEnableVertexAttribArray(0);
		glVertexAttribDivisor(0, 1);

		glBindVertexArray(0);
		glBindFramebuffer(GL_FRAMEBUFFER, plugin.awtContext.getFramebuffer(false));
		checkGLErrors();
	}

	public void destroy() {
		glDeleteFramebuffers(fbo);
		glDeleteTextures(tex);
		glDeleteBuffers(vbo);
		glDeleteVertexArrays(vao);
		Arrays.fill(fbo, 0);
		Arrays.fill(tex, 0);
		vao = vbo = 0;
	}

	public void resetHistory() {
		resetHistory = true;
	}

	public void rebase(int deltaBaseX, int deltaBaseY) {
		originX -= deltaBaseX * Perspective.LOCAL_TILE_SIZE;
		originZ -= deltaBaseY * Perspective.LOCAL_TILE_SIZE;
	}

	public void update() {
		displacerCount = 0;
		if (!plugin.configCharacterDisplacement)
			return;

		var localPlayer = client.getLocalPlayer();
		var lp = localPlayer == null ? null : localPlayer.getLocalLocation();
		if (lp != null) {
			float oldX = originX, oldZ = originZ;
			// Snap to whole texels to avoid shimmering as the player moves
			float texelSize = (float) DISPLACEMENT_MAP_SIZE / DISPLACEMENT_MAP_RESOLUTION;
			originX = floor(lp.getX() / texelSize) * texelSize - DISPLACEMENT_MAP_SIZE / 2f;
			originZ = floor(lp.getY() / texelSize) * texelSize - DISPLACEMENT_MAP_SIZE / 2f;
			shiftX += round((originX - oldX) / texelSize);
			shiftZ += round((originZ - oldZ) / texelSize);
		}
		uboDisplacement.displacementWindow.set(originX, originZ, 1f / DISPLACEMENT_MAP_SIZE, 0);

		instances.clear();
		displacerCount = displacementManager.writeCharacterPositions(instances);
		instances.flip();
		if (displacerCount > 0) {
			glBindBuffer(GL_ARRAY_BUFFER, vbo);
			glBufferSubData(GL_ARRAY_BUFFER, 0, instances);
		}
	}

	public void render(RenderState renderState) {
		if (!plugin.configCharacterDisplacement || fbo[CURRENT] == 0)
			return;

		frameTimer.begin(RENDER_DISPLACEMENT);
		renderState.viewport.set(0, 0, DISPLACEMENT_MAP_RESOLUTION, DISPLACEMENT_MAP_RESOLUTION);
		renderState.drawBuffer.set(GL_COLOR_ATTACHMENT0);
		renderState.disable.set(GL_DEPTH_TEST);
		renderState.disable.set(GL_CULL_FACE);
		renderState.disable.set(GL_BLEND);
		renderState.vao.setVao(vao);

		// Draw this frame's displacers, summing overlapping ones
		renderState.framebuffer.set(GL_FRAMEBUFFER, fbo[CURRENT]);
		renderState.apply();
		glClearBufferfv(GL_COLOR, 0, new float[4]);
		if (displacerCount > 0) {
			renderState.enable.set(GL_BLEND);
			renderState.blendFunc.set(GL_ONE, GL_ONE, GL_ONE, GL_ONE);
			renderState.program.set(displacementProgram);
			renderState.apply();
			glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, displacerCount);
			renderState.disable.set(GL_BLEND);
		}

		// Combine with the faded history. The history is held while there are no displacers, e.g. during scene loads.
		int next = 1 - history;
		float fade = displacerCount == 0 ? 1 : exp(-FADE_SPEED * min(plugin.deltaTime, MAX_FADE_DELTA));
		if (resetHistory)
			fade = 0;
		renderState.framebuffer.set(GL_FRAMEBUFFER, fbo[next]);
		renderState.program.set(combineProgram);
		renderState.apply();
		combineProgram.uniShift.set(shiftX, shiftZ);
		combineProgram.uniFade.set(fade);
		glActiveTexture(TEXTURE_UNIT_DISPLACEMENT_MAP);
		glBindTexture(GL_TEXTURE_2D, tex[history]);
		glDrawArrays(GL_TRIANGLES, 0, 3);

		// The scene samples the unit that the history texture was bound to
		glBindTexture(GL_TEXTURE_2D, tex[next]);
		history = next;
		resetHistory = false;
		shiftX = shiftZ = 0;
		frameTimer.end(RENDER_DISPLACEMENT);
	}
}
