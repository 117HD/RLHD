package rs117.hd.opengl.shader;

import static org.lwjgl.opengl.GL33C.*;

public class CharacterDisplacementShaderProgram extends ShaderProgram {
	public CharacterDisplacementShaderProgram() {
		super(t -> t
			.add(GL_VERTEX_SHADER, "character_displacement_vert.glsl")
			.add(GL_FRAGMENT_SHADER, "character_displacement_frag.glsl"));
	}
}
