package dev.skinset.core;

import dev.skinset.cape.CapeProviders;
import dev.skinset.cape.CapeProviders.Provider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapeHostsTest {
	@Test
	void theProvidersOwnAddressesAreAllowed() {
		assertTrue(CapeProviders.allowedUrl(Provider.OPTIFINE, "http://s.optifine.net/capes/Steve.png")); // https does not answer there
		assertTrue(CapeProviders.allowedUrl(Provider.LABYMOD, "https://dl.labymod.net/capes/00000000-0000-0000-0000-000000000001"));
		assertTrue(CapeProviders.allowedUrl(Provider.MINECRAFTCAPES, "https://api.minecraftcapes.net/profile/abc"));
		assertTrue(CapeProviders.allowedUrl(Provider.COSMETICA, "https://api.cosmetica.cc/users/x/cape"));
	}

	@Test
	void otherHostsAreNot() {
		assertFalse(CapeProviders.allowedUrl(Provider.OPTIFINE, "http://evil.example/capes/Steve.png"));
		assertFalse(CapeProviders.allowedUrl(Provider.OPTIFINE, "http://s.optifine.net.evil.example/x.png"));
		assertFalse(CapeProviders.allowedUrl(Provider.LABYMOD, "https://dl.labymod.net.evil.example/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.COSMETICA, "https://evilcosmetica.cc/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.MINECRAFTCAPES, "https://user@api.minecraftcapes.net/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.MINECRAFTCAPES, "https://api.cosmetica.cc/x")); // another provider's host
	}

	@Test
	void plainHttpIsOnlyForOptifine() {
		assertFalse(CapeProviders.allowedUrl(Provider.LABYMOD, "http://dl.labymod.net/capes/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.COSMETICA, "http://api.cosmetica.cc/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.OPTIFINE, "ftp://s.optifine.net/x"));
		assertFalse(CapeProviders.allowedUrl(Provider.OPTIFINE, "not a url"));
	}
}
