package dev.skinset.client;

import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinPreset;
import dev.skinset.core.SkinSources;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * Notices a skin that was put on the account outside the mod (the launcher, minecraft.net, another mod): asks Mojang
 * which skin the account wears now and compares the picture with the account's library. A look that matches is marked
 * as worn; a skin the library does not have yet is added to it. Nothing is ever uploaded, only read.
 */
public final class AccountSkin {
	/** Mojang limits the profile lookup, so one account is asked at most once a minute (unless asked to force it). */
	private static final long COOLDOWN_MS = 60_000;

	private static String checkedAccount;
	private static long checkedAt;
	private static boolean running;

	/** What the check found: the look that is worn, and whether it had to be added to the library. */
	public record Result(SkinPreset preset, boolean added) {
	}

	/** What the background part found: the account's skin, and the look of the library with the same picture (its id), if any. */
	private record Found(SkinSources.Fetched fetched, String matchId) {
	}

	private AccountSkin() {
	}

	/** Asks in the background; {@code done} runs on the render thread, only when there is something to show. */
	public static void check(boolean force, Consumer<Result> done) {
		Minecraft mc = Minecraft.getInstance();
		var user = mc.getUser();
		if (user == null || user.getProfileId() == null || running || OfflineMode.active()) {
			return;
		}
		String account = PresetStore.currentAccount();
		if (!force && account.equals(checkedAccount) && System.currentTimeMillis() - checkedAt < COOLDOWN_MS) {
			return;
		}
		if (LocalAppearance.skin() != null || AppearanceService.syncing()) {
			return; // a look from this session is being worn or sent: the mod already knows what is on the account
		}
		running = true;
		String uuid = user.getProfileId().toString();
		dev.skinset.core.Net.supply(() -> {
			try {
				SkinSources.Fetched fetched = SkinSources.fetch(uuid);
				// Hashing the pictures of the whole library is slow: done here, off the render thread, from its snapshot.
				String matchId = PresetStore.get().idWithHash(PresetStore.hash(SkinImages.normalize(fetched.png()).png()));
				return new Found(fetched, matchId);
			} catch (SkinException e) {
				throw new CompletionException(e);
			}
		}).whenComplete((found, error) -> mc.execute(() -> {
			running = false;
			checkedAccount = account;
			checkedAt = System.currentTimeMillis();
			if (error != null || found == null || !account.equals(PresetStore.currentAccount())) {
				return; // offline, rate limited, or another account was picked meanwhile
			}
			try {
				PresetStore store = PresetStore.get();
				SkinSources.Fetched fetched = found.fetched();
				SkinPreset match = found.matchId() == null ? null : store.byId(found.matchId());
				boolean added = match == null;
				if (added) {
					match = store.add(Component.translatable("skinset.account_skin", fetched.name()).getString(), fetched.model(), fetched.png());
				}
				store.setAppliedId(match.id);
				done.accept(new Result(match, added));
			} catch (SkinException ignored) {
				// A skin the mod cannot read (an old or odd picture): left alone.
			}
		}));
	}
}
