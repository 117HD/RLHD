package rs117.hd.config;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum SsaoMode {
	DISABLED("Disabled", 0),
	LOW("Low", 2),
	MEDIUM("Medium", 1),
	HIGH("High", 1);

	private final String name;
	// Divisor of the scene resolution the occlusion is rendered at
	private final int resolutionDivisor;

	@Override
	public String toString() {
		return name;
	}
}
