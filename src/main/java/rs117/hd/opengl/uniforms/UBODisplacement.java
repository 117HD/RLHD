package rs117.hd.opengl.uniforms;

import javax.inject.Singleton;
import rs117.hd.utils.buffer.GLBuffer;

import static org.lwjgl.opengl.GL33C.*;

@Singleton
public class UBODisplacement extends UniformBuffer<GLBuffer> {
	public Property windDirectionX = addProperty(PropertyType.Float, "windDirectionX");
	public Property windDirectionZ = addProperty(PropertyType.Float, "windDirectionZ");
	public Property windStrength = addProperty(PropertyType.Float, "windStrength");
	public Property windCeiling = addProperty(PropertyType.Float, "windCeiling");
	public Property windOffset = addProperty(PropertyType.Float, "windOffset");

	// xy: world-space origin of the displacement map, z: reciprocal of its world-space size
	public Property displacementWindow = addProperty(PropertyType.FVec4, "displacementWindow");

	public UBODisplacement() {
		super(GL_DYNAMIC_DRAW);
	}
}
