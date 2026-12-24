package rs117.hd.opengl.shader;

import java.io.IOException;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.GL_CAPS;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_SCENE_DEPTH;
import static rs117.hd.HdPlugin.TEXTURE_UNIT_SSAO;

public class SsaoShaderProgram extends ShaderProgram {
	private final UniformTexture uniSceneDepth = addUniformTexture("sceneDepthTexture");
	private final UniformTexture uniSsao = addUniformTexture("ssaoTexture");

	protected boolean blur;

	public SsaoShaderProgram() {
		super(t -> t
			.add(GL_VERTEX_SHADER, "tiled_lighting_vert.glsl")
			.add(GL_FRAGMENT_SHADER, "ssao_frag.glsl"));
		uniSsao.ignoreMissing = true;
	}

	@Override
	protected void initialize() {
		uniSceneDepth.set(TEXTURE_UNIT_SCENE_DEPTH);
		uniSsao.set(TEXTURE_UNIT_SSAO);
	}

	@Override
	public void compile(ShaderIncludes includes) throws ShaderException, IOException {
		super.compile(includes.copy()
			.define("SSAO_BLUR", blur)
			.define("TEXTURE_GATHER", GL_CAPS.OpenGL40 || GL_CAPS.GL_ARB_texture_gather));
	}

	public static class Blur extends SsaoShaderProgram {
		public Blur() { blur = true; }
	}
}
