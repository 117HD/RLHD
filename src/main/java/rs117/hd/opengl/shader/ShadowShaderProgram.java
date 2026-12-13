package rs117.hd.opengl.shader;

import java.io.IOException;
import rs117.hd.config.ShadowMode;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_GAME;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_MAP;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_FACE_INDICES;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_MODEL_DATA;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_TEXTURED_FACES;

public abstract class ShadowShaderProgram extends ShaderProgram {
	protected final UniformTexture uniTextureArray = addUniformTexture("textureArray");
	protected final UniformTexture uniTextureFaces = addUniformTexBuffer("textureFaces");
	protected final UniformTexture uniModelData = addUniformTexBuffer("modelData");
	protected final UniformTexture uniCharacterDisplacementMap = addUniformTexture("characterDisplacementMap");
	protected final UniformTexture uniFaceIndices = addUniformTexBuffer("faceIndices");

	protected ShadowMode mode;

	ShadowShaderProgram() {
		super(t -> t
			.add(GL_VERTEX_SHADER, "shadow_vert.glsl")
			.add(GL_FRAGMENT_SHADER, "shadow_frag.glsl"));
		uniCharacterDisplacementMap.ignoreMissing = true;
	}

	@Override
	protected void initialize() {
		uniTextureArray.set(TEXTURE_UNIT_GAME);
		uniTextureFaces.set(TEXTURE_UNIT_TEXTURED_FACES);
		uniModelData.set(TEXTURE_UNIT_MODEL_DATA);
		uniFaceIndices.set(TEXTURE_UNIT_FACE_INDICES);
		uniCharacterDisplacementMap.set(TEXTURE_UNIT_DISPLACEMENT_MAP);
	}

	@Override
	public void compile(ShaderIncludes includes) throws ShaderException, IOException {
		super.compile(includes.copy().define("SHADOW_MODE", mode));
	}

	public static class Fast extends ShadowShaderProgram {
		public Fast() {
			mode = ShadowMode.FAST;
			uniTextureArray.ignoreMissing = true;
		}
	}

	public static class Detailed extends ShadowShaderProgram {
		public Detailed() {
			mode = ShadowMode.DETAILED;
		}
	}

	public static class Legacy extends ShadowShaderProgram {
		public Legacy setMode(ShadowMode mode) {
			this.mode = mode;
			uniTextureArray.ignoreMissing = mode != ShadowMode.DETAILED;
			uniTextureFaces.ignoreMissing = true;
			uniModelData.ignoreMissing = true;
			uniFaceIndices.ignoreMissing = true;
			return this;
		}

		@Override
		public void compile(ShaderIncludes includes) throws ShaderException, IOException {
			if (mode == ShadowMode.DETAILED) {
				shaderTemplate.add(GL_GEOMETRY_SHADER, "shadow_geom.glsl");
			} else {
				shaderTemplate.remove(GL_GEOMETRY_SHADER);
			}
			super.compile(includes);
		}
	}
}
