package rs117.hd.opengl.shader;

import static org.lwjgl.opengl.GL33C.*;

public class DisplacementShaderProgram extends ShaderProgram {
	public DisplacementShaderProgram() {
		super(t -> t
			.add(GL_VERTEX_SHADER, "displacement_vert.glsl")
			.add(GL_FRAGMENT_SHADER, "displacement_frag.glsl"));
	}
}
