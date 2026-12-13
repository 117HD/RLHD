package rs117.hd.overlays;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.utils.HDUtils;

import static org.lwjgl.opengl.GL33C.*;
import static rs117.hd.renderer.zone.ZoneRenderer.TEXTURE_UNIT_DISPLACEMENT_MAP;

@Slf4j
@Singleton
public class CharacterDisplacementOverlay extends ShaderOverlay<CharacterDisplacementOverlay.Shader> {
	static class Shader extends ShaderOverlay.Shader {
		private final UniformTexture uniDisplacementMap = addUniformTexture("characterDisplacementMap");

		public Shader() {
			super(t -> t.add(GL_FRAGMENT_SHADER, "overlays/character_displacement_overlay_frag.glsl"));
		}

		@Override
		protected void initialize() {
			uniDisplacementMap.set(TEXTURE_UNIT_DISPLACEMENT_MAP);
		}
	}

	@Inject
	private HdPlugin plugin;

	@Override
	public boolean isHidden() {
		return super.isHidden() || !plugin.configCharacterDisplacement;
	}

	@Override
	public Dimension render(Graphics2D g) {
		Dimension dim = super.render(g);
		if (!isHidden()) {
			g.setColor(Color.YELLOW);
			HDUtils.drawStringCentered(g, "Character displacement map (R/B: horizontal, G: vertical)", dim.width / 2.0f, dim.height + 10);
		}
		return dim;
	}
}
