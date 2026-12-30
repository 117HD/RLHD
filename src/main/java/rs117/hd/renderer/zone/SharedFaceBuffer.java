package rs117.hd.renderer.zone;

import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.utils.buffer.GLBuffer;
import rs117.hd.utils.buffer.GLTextureBuffer;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.utils.MathUtils.*;

/**
 * Holds the textured face data of many zones in one texture buffer, so that it only needs to be bound once.
 * Switching texture buffers between every zone is very expensive with some drivers, such as Mesa's Intel driver.
 * Must only be accessed from the client thread.
 */
@Slf4j
public final class SharedFaceBuffer {
	private static final long INITIAL_CAPACITY = 32 * MiB;
	private static final int BYTES_PER_TEXEL = 12;

	private final GLTextureBuffer tbo = new GLTextureBuffer("SharedFaces::TBO", GL_STATIC_DRAW);
	private final long maxCapacity;

	// Free ranges below the end, as start -> length, in faces. Adjacent ranges are always merged
	private final TreeMap<Integer, Integer> freeRanges = new TreeMap<>();
	private int end;

	public final class Range {
		public final int start, length;
		private boolean freed;

		private Range(int start, int length) {
			this.start = start;
			this.length = length;
		}

		public int getTexId() {
			return tbo.getTexId();
		}

		/** The number of ints preceding this range in the shared buffer */
		public int getOffsetInts() {
			return start * (Zone.TEXTURE_SIZE / Integer.BYTES);
		}

		public void upload(GLBuffer source, long numBytes) {
			if (freed || tbo.id == 0)
				return;
			long capacity = (long) length * Zone.TEXTURE_SIZE;
			if (numBytes > capacity) {
				log.error("Zone face data exceeds its estimated size: {} > {}", numBytes, capacity);
				numBytes = capacity;
			}
			source.copyTo(tbo, 0, (long) start * Zone.TEXTURE_SIZE, numBytes);
		}

		public void free() {
			if (freed)
				return;
			freed = true;
			release(start, length);
		}
	}

	public SharedFaceBuffer() {
		maxCapacity = (long) glGetInteger(GL_MAX_TEXTURE_BUFFER_SIZE) * BYTES_PER_TEXEL;
		tbo.initialize(min(INITIAL_CAPACITY, floorPow2(maxCapacity)));
	}

	public void destroy() {
		tbo.destroy();
		freeRanges.clear();
		end = 0;
	}

	/** Returns null if the data can't fit, in which case the zone should use its own buffer */
	public Range allocate(int faceCount) {
		assert faceCount > 0;
		for (Map.Entry<Integer, Integer> entry : freeRanges.entrySet()) {
			int start = entry.getKey();
			int length = entry.getValue();
			if (length < faceCount)
				continue;
			freeRanges.remove(start);
			if (length > faceCount)
				freeRanges.put(start + faceCount, length - faceCount);
			return new Range(start, faceCount);
		}

		long usedBytes = (long) end * Zone.TEXTURE_SIZE;
		long extraBytes = (long) faceCount * Zone.TEXTURE_SIZE;
		if (usedBytes + extraBytes > tbo.size) {
			if (ceilPow2(usedBytes + extraBytes) > maxCapacity)
				return null;
			log.debug("Growing shared face buffer beyond {} MiB", tbo.size / MiB);
			// This keeps the existing contents and texture ID
			tbo.ensureCapacity(usedBytes, extraBytes);
		}

		var range = new Range(end, faceCount);
		end += faceCount;
		return range;
	}

	private void release(int start, int length) {
		var prev = freeRanges.floorEntry(start);
		if (prev != null && prev.getKey() + prev.getValue() == start) {
			freeRanges.remove(prev.getKey());
			start = prev.getKey();
			length += prev.getValue();
		}
		Integer nextLength = freeRanges.remove(start + length);
		if (nextLength != null)
			length += nextLength;

		if (start + length == end) {
			end = start;
		} else {
			freeRanges.put(start, length);
		}
	}

	private static long floorPow2(long x) {
		return Long.highestOneBit(x);
	}

	@Override
	public String toString() {
		int free = 0;
		for (int length : freeRanges.values())
			free += length;
		return String.format(
			"%.1f MiB used of %.1f MiB, %d gaps",
			(double) (end - free) * Zone.TEXTURE_SIZE / MiB, (double) tbo.size / MiB, freeRanges.size()
		);
	}
}
