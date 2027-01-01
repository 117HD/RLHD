package rs117.hd.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import rs117.hd.opengl.GLState;
import rs117.hd.opengl.shader.ShaderProgram;

import static org.lwjgl.opengl.GL33C.*;
import static org.lwjgl.opengl.GL40.GL_DRAW_INDIRECT_BUFFER;
import static org.lwjgl.opengl.GL43C.GL_SHADER_STORAGE_BUFFER;

public final class RenderState {
	private final List<GLState> states = new ArrayList<>();

	public final GLFramebuffer framebuffer = addState(GLFramebuffer::new);
	public final GLFramebufferTextureLayer framebufferTextureLayer = addState(GLFramebufferTextureLayer::new);
	public final GLDrawBuffer drawBuffer = addState(GLDrawBuffer::new);
	public final GLShaderProgram program = addState(GLShaderProgram::new);
	public final GLViewport viewport = addState(GLViewport::new);
	public final GLVao vao = addState(GLVao::new);
	public final GLIdo ido = addState(GLIdo::new);
	public final GLUbo ubo = addState(GLUbo::new);
	public final GLDepthMask depthMask = addState(GLDepthMask::new);
	public final GLDepthFunc depthFunc = addState(GLDepthFunc::new);
	public final GLColorMask colorMask = addState(GLColorMask::new);
	public final GLBlendFunc blendFunc = addState(GLBlendFunc::new);
	public final GLPolygonOffset polygonOffset = addState(GLPolygonOffset::new);
	public final GLCullFace cullFace = addState(GLCullFace::new);
	public final GLEnable enable = addState(GLEnable::new);
	public final GLDisable disable = addState(GLDisable::new);
	public final GLTextureBinding texture = addState(GLTextureBinding::new);
	public final GLShaderStorageBinding shaderStorage = addState(GLShaderStorageBinding::new);

	public void apply() {
		for (GLState state : states)
			state.apply();
	}

	public void reset() {
		for (GLState state : states)
			state.reset();
	}

	private <T extends GLState> T addState(Supplier<T> supplier) {
		T state = supplier.get();
		states.add(state);
		return state;
	}

	public static final class GLFramebuffer extends GLState.IntArray {
		private GLFramebuffer() {
			super(2);
		}

		@Override
		protected void applyValues(int[] values) { glBindFramebuffer(values[0], values[1]); }
	}

	public static final class GLFramebufferTextureLayer extends GLState.IntArray {
		private GLFramebufferTextureLayer() { super(5); }

		@Override
		protected void applyValues(int[] values) {
			glFramebufferTextureLayer(values[0], values[1], values[2], values[3], values[4]);
		}
	}

	public static final class GLViewport extends GLState.IntArray {
		private GLViewport() {
			super(4);
		}

		@Override
		protected void applyValues(int[] values) { glViewport(values[0], values[1], values[2], values[3]); }
	}

	public static final class GLShaderProgram extends GLState.Object<ShaderProgram> {
		@Override
		protected void applyValue(ShaderProgram program) { program.use(); }
	}

	public static final class GLDrawBuffer extends GLState.Int {
		@Override
		protected void applyValue(int buf) { glDrawBuffer(buf); }
	}

	public static final class GLVao extends GLState {
		private int vao, ebo;
		private int appliedVao, appliedEbo;

		public void setVao(int vao) {
			setVaoAndEbo(vao, 0);
		}

		public void setVaoAndEbo(int vao, int ebo) {
			this.vao = vao;
			this.ebo = ebo;
			hasValue = true;
		}

		@Override
		protected void internalApply() {
			boolean vaoChanged = !hasApplied || vao != appliedVao;
			if (vaoChanged) {
				glBindVertexArray(vao);
				appliedVao = vao;
				appliedEbo = 0;
			}

			if (ebo != 0 && (vaoChanged || ebo != appliedEbo)) {
				glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
				appliedEbo = ebo;
			}
		}

		@Override
		public void reset() {
			super.reset();
			vao = 0;
			ebo = 0;
			appliedVao = 0;
			appliedEbo = 0;
		}
	}

	public static final class GLIdo extends GLState.Int {
		@Override
		protected void applyValue(int ebo) { glBindBuffer(GL_DRAW_INDIRECT_BUFFER, ebo); }
	}

	public static final class GLUbo extends GLState.Int {
		@Override
		protected void applyValue(int ubo) { glBindBuffer(GL_UNIFORM_BUFFER, ubo); }
	}

	public static final class GLTextureBinding extends GLState {
		private static final int MAX_TEXTURE_UNITS = 64;

		private final int[] boundTextureTargets = new int[MAX_TEXTURE_UNITS];
		private final int[] boundTextureIds = new int[MAX_TEXTURE_UNITS];

		private int activeTextureUnit = -1;

		public GLTextureBinding() {
			Arrays.fill(boundTextureTargets, -1);
			Arrays.fill(boundTextureIds, -1);
		}

		public void set(int textureUnit, int target, int texId) {
			int unitIndex = textureUnit - GL_TEXTURE0;
			if (unitIndex >= 0 && unitIndex < MAX_TEXTURE_UNITS) {
				if (boundTextureTargets[unitIndex] == target && boundTextureIds[unitIndex] == texId)
					return;
				if (activeTextureUnit != textureUnit) {
					glActiveTexture(textureUnit);
					activeTextureUnit = textureUnit;
				}
				glBindTexture(target, texId);
				boundTextureTargets[unitIndex] = target;
				boundTextureIds[unitIndex] = texId;
				return;
			}

			// Fallback for unexpected unit indices.
			if (activeTextureUnit != textureUnit) {
				glActiveTexture(textureUnit);
				activeTextureUnit = textureUnit;
			}
			glBindTexture(target, texId);
		}

		@Override
		public void reset() {
			super.reset();
			Arrays.fill(boundTextureTargets, -1);
			Arrays.fill(boundTextureIds, -1);
			activeTextureUnit = -1;
		}
	}

	public static final class GLShaderStorageBinding extends GLState {
		private static final int MAX_BINDING_POINTS = 16;

		private final int[] boundBufferIds = new int[MAX_BINDING_POINTS];

		public GLShaderStorageBinding() {
			Arrays.fill(boundBufferIds, -1);
		}

		public void set(int bindingIndex, int bufferId) {
			if (bindingIndex >= 0 && bindingIndex < MAX_BINDING_POINTS) {
				if (boundBufferIds[bindingIndex] == bufferId)
					return;
				glBindBufferBase(GL_SHADER_STORAGE_BUFFER, bindingIndex, bufferId);
				boundBufferIds[bindingIndex] = bufferId;
				return;
			}

			glBindBufferBase(GL_SHADER_STORAGE_BUFFER, bindingIndex, bufferId);
		}

		@Override
		public void reset() {
			super.reset();
			Arrays.fill(boundBufferIds, -1);
		}
	}

	public static final class GLDepthMask extends GLState.Bool {
		@Override
		protected void applyValue(boolean enabled) { glDepthMask(enabled); }
	}

	public static final class GLDepthFunc extends GLState.Int {
		@Override
		protected void applyValue(int func) { glDepthFunc(func); }
	}

	public static final class GLCullFace extends GLState.Int {
		@Override
		protected void applyValue(int mode) { glCullFace(mode); }
	}

	public static final class GLBlendFunc extends GLState.IntArray {
		private GLBlendFunc() {
			super(4);
		}

		@Override
		protected void applyValues(int[] values) { glBlendFuncSeparate(values[0], values[1], values[2], values[3]); }
	}

	public static final class GLPolygonOffset extends GLState.FloatArray {
		public GLPolygonOffset() {
			super(2);
		}

		@Override
		protected void applyValues(float[] values) { glPolygonOffset(values[0], values[1]); }
	}

	public static final class GLColorMask extends GLState.BoolArray {
		private GLColorMask() {
			super(4);
		}

		@Override
		protected void applyValues(boolean[] values) { glColorMask(values[0], values[1], values[2], values[3]); }
	}

	public final class GLEnable extends GLState.IntSet {
		@Override
		protected void applyTarget(int target) { glEnable(target); }

		public void set(int target) {
			add(target);
			disable.remove(target);
		}
	}

	public final class GLDisable extends GLState.IntSet {
		@Override
		protected void applyTarget(int target) { glDisable(target); }

		public void set(int target) {
			add(target);
			enable.remove(target);
		}
	}
}
