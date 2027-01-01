package rs117.hd.utils.buffer;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import static org.lwjgl.opengl.ARBShaderStorageBufferObject.GL_SHADER_STORAGE_BUFFER;
import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.HdPlugin.GL_CAPS;
import static rs117.hd.HdPlugin.SUPPORTS_SHADER_STORAGE;

@Slf4j
public class GLShaderStorage extends GLBuffer {
	public static boolean isRGBASupported() { return GL_CAPS.GL_ARB_texture_buffer_object; }

	private static final int MIN_SIZE = Integer.BYTES * 4;

	private final boolean shaderStorage = SUPPORTS_SHADER_STORAGE;
	private final int internalFormat;

	private int texId;

	@Getter
	private int bindingIndex = -1;
	@Getter
	private int textureUnit = -1;

	public GLShaderStorage(String name, int usage) {
		this(name, usage, 0);
	}

	public GLShaderStorage(String name, int usage, int storageFlags) {
		super(name, SUPPORTS_SHADER_STORAGE ? GL_SHADER_STORAGE_BUFFER : GL_TEXTURE_BUFFER, usage, storageFlags);

		internalFormat = isRGBASupported() ? GL_RGBA32I : GL_RGB32I;
	}

	/** Associates the binding point & texture unit shaders read this buffer through, whether storage buffer or texture buffer. */
	public GLShaderStorage initialize(long initialCapacity, int bindingIndex, int textureUnit) {
		this.bindingIndex = bindingIndex;
		this.textureUnit = textureUnit;

		return initialize(initialCapacity);
	}

	@Override
	public GLShaderStorage initialize(long initialCapacity) {
		assert bindingIndex != -1 && textureUnit != -1 : "Use initialize(initialCapacity, bindingIndex, textureUnit)";
		super.initialize(initialCapacity);

		if (shaderStorage)
			return this;

		texId = glGenTextures();
		glBindTexture(target, texId);
		glTexBuffer(target, internalFormat, id);
		glBindTexture(target, 0);

		return this;
	}

	@Override
	public boolean ensureCapacity(long byteOffset, long numBytes) {
		// Ensure we have enough capacity to provide a full texel, otherwise sampling will fail in shader
		if(!shaderStorage && (byteOffset + numBytes) < MIN_SIZE)
			numBytes = MIN_SIZE - byteOffset;

		final int oldId = id;
		final boolean resized = super.ensureCapacity(byteOffset, numBytes);

		if (!shaderStorage && texId != 0 && oldId != id) {
			glBindTexture(target, texId);
			glTexBuffer(target, internalFormat, id);
			glBindTexture(target, 0);
		}

		return resized;
	}

	public int getTexId() {
		assert !shaderStorage : "Attempted to get texture id of non-texture buffer";
		return texId;
	}

	@Override
	public void destroy() {
		if (texId != 0)
			glDeleteTextures(texId);
		texId = 0;

		super.destroy();
	}
}
