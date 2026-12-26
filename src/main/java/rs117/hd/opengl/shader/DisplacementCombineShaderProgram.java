package rs117.hd.opengl.shader;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_CURRENT;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_MAP;

public class DisplacementCombineShaderProgram extends ShaderProgram {
	private final UniformTexture uniHistoryMap = addUniformTexture("historyMap");
	private final UniformTexture uniCurrentMap = addUniformTexture("currentMap");
	public final Uniform2i uniShift = addUniform2i("shift");
	public final Uniform1f uniFade = addUniform1f("fade");

	public DisplacementCombineShaderProgram() {
		super(t -> t
			.add(GL_VERTEX_SHADER, "displacement_combine_vert.glsl")
			.add(GL_FRAGMENT_SHADER, "displacement_combine_frag.glsl"));
	}

	@Override
	protected void initialize() {
		uniHistoryMap.set(TEXTURE_UNIT_DISPLACEMENT_MAP);
		uniCurrentMap.set(TEXTURE_UNIT_DISPLACEMENT_CURRENT);
	}
}
