package dev.skinset.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.skinset.gui.SettingsScreen;

/** The config button in Mod Menu's list (Fabric). Named only by the "modmenu" entrypoint, so Mod Menu stays optional. */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return SettingsScreen::new;
	}
}
