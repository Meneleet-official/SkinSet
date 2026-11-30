package dev.skinset.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Local-only preset library in the shared folder: one for all accounts, or (a setting) one for each. */
public final class PresetStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	/** How long a save waits for another game's lock: this may run on the render thread. */
	private static final long LOCK_WAIT_MS = 300;
	/** The wait before memory is given up for another library (an account switch). */
	private static final long SWITCH_WAIT_MS = 2_000;
	/** This game folder's own copy (older versions kept the library here); its skins are moved to the shared library once. */
	private final Path instanceRoot;
	/** The folder of every library on this computer, shared by all game folders (modpacks). */
	private final Path base;
	/** The library in use: {@code <base>/accounts/shared}, or {@code <base>/accounts/<uuid>} when each account has its own. */
	private Path root;
	private static final String SHARED = "shared";
	/** How the libraries are kept. In the shared folder, so every game folder agrees. */
	private final Path modeFile;
	private boolean perAccount;
	private String account;
	private long indexStamp;
	private Path index;
	private final List<SkinPreset> presets = new ArrayList<>();
	/** Looks whose picture cannot be found right now. Not shown, but kept in the index: a drive that comes back brings them back. */
	private final List<SkinPreset> unavailable = new ArrayList<>();
	/** The index exists but cannot be read at the moment (locked, a drive gone): nothing may be written over it until it can. */
	private boolean blocked;
	/** The index (or a look's picture) did not reach the disk. */
	private boolean indexWriteFailed;
	/** Memory holds changes of the index that are not on the disk yet: they are tried again, and nothing reloads over them. */
	private boolean pending;
	private final java.util.function.LongPredicate retry = this::retrySave;
	/** One of the small files (folders, order, layout, state) did not reach the disk. */
	private boolean smallWriteFailed;
	private int recovered;
	private Path foldersFile;
	private Path stateFile;
	/** Which look this account wears and which one was selected last (kept with the account's library). */
	private State state = new State();
	/** Folders that exist even when empty; folders named only by a look are added in {@link #folders()}. */
	private final java.util.TreeSet<String> extraFolders = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);

	private static final class State {
		String applied;
		String selected;
		/** The look worn before the one that is worn now, for "back to the previous look". */
		String previous;
		/** When each look was last put on by this account: look id to epoch milliseconds. */
		java.util.Map<String, Long> worn;
		/** The look whose picture changed (its file was saved) after it went to the account, so the account has an older one. */
		String stale;
	}

	/** How many "last worn" times an account keeps; the oldest go first. */
	private static final int WORN_KEPT = 64;

	/** Copies the account's "last worn" times onto the looks that are loaded. */
	private void applyWorn() {
		for (SkinPreset p : presets) {
			Long at = state.worn == null ? null : state.worn.get(p.id);
			p.lastWorn = at == null ? 0 : at;
		}
	}

	private static final class Mode {
		boolean perAccount;
	}

	/** Made on first use, so that the class can be loaded (and tested on a folder of its own) without a running game. */
	private static final class Holder {
		static final PresetStore INSTANCE = new PresetStore();
	}

	private PresetStore() {
		this(Platform.configDir().resolve("skinset"), LibraryPaths.sharedRoot(), currentAccount());
	}

	PresetStore(Path instanceRoot, Path base, String account) {
		this.instanceRoot = instanceRoot;
		this.base = base;
		this.modeFile = base.resolve("library-mode.json");
		migrate();
		loadMode();
		useAccount(account);
	}

	private void loadMode() {
		try {
			if (Files.isRegularFile(modeFile)) {
				Mode read = GSON.fromJson(Files.readString(modeFile, StandardCharsets.UTF_8), Mode.class);
				perAccount = read != null && read.perAccount;
			}
		} catch (Exception e) {
			Log.LOG.warn("Could not read {}", modeFile.getFileName(), e);
		}
	}

	/** Do all the Minecraft accounts on this computer use one library? */
	public boolean sharedLibrary() {
		return !perAccount;
	}

	/**
	 * Switches between one library for all accounts and one for each. The accounts' own libraries are never changed:
	 * turning the common one on copies in whatever it does not have yet, and turning it off goes back to them as they were.
	 */
	public synchronized void setSharedLibrary(boolean shared) {
		if (shared == sharedLibrary()) {
			return;
		}
		retrySave(SWITCH_WAIT_MS); // under the old mode's paths
		perAccount = !shared;
		Mode mode = new Mode();
		mode.perAccount = perAccount;
		write(modeFile, mode);
		openLibrary(shared);
	}

	/** The id of the Minecraft account in use (the UUID of the session), or "offline" when there is none. */
	public static String currentAccount() {
		try {
			var user = net.minecraft.client.Minecraft.getInstance().getUser();
			if (user != null && user.getProfileId() != null) {
				return user.getProfileId().toString();
			}
		} catch (RuntimeException ignored) {
			// Too early in start-up to know: the offline library is used.
		}
		return "offline";
	}

	public String account() {
		return account;
	}

	/**
	 * Switches to another account (loading its library when each has its own); a no-op for the one already in use. The
	 * first account ever to use SkinSet takes over the old single library, once.
	 */
	public synchronized void useAccount(String key) {
		if (key.equals(account)) {
			return;
		}
		retrySave(SWITCH_WAIT_MS);
		account = key;
		openLibrary(false);
	}

	private void openLibrary(boolean merge) {
		Path own = base.resolve("accounts").resolve(account.replaceAll("[^A-Za-z0-9._-]", "_"));
		root = perAccount ? own : base.resolve("accounts").resolve(SHARED);
		Path before = index;
		index = root.resolve("presets.json");
		foldersFile = root.resolve("folders.json");
		orderFile = root.resolve("folder-order.json");
		layoutFile = root.resolve("layout.json");
		stateFile = own.resolve("state.json"); // what an account wears stays its own, whichever library it uses
		boolean adopted = adoptOldLibrary();
		if (!perAccount && (merge || !Files.isRegularFile(index))) {
			mergeAccounts(own);
		}
		state = new State();
		if (pending && index.equals(before)) {
			loadState(); // the same library, with changes still to be written: memory is newer than the disk
			return;
		}
		if (pending) {
			Log.LOG.warn("Changes of the skin library at {} could not be saved before leaving it", before);
			pending = false;
		}
		presets.clear();
		extraFolders.clear();
		folderOrder.clear();
		layout.clear();
		load();
		loadState();
		if (adopted) {
			Settings legacy = Settings.get(); // the marks of the old single library belong to that first account
			state.applied = legacy.appliedPresetId;
			state.selected = legacy.selectedPresetId;
			saveState();
		}
	}

	/**
	 * Copies the looks of every account's own library into the common one, skipping pictures it already has. The account
	 * in use goes first, so that its looks keep their ids (what it wears) and, when the common library is new, its order
	 * of folders and looks becomes the common order.
	 */
	private void mergeAccounts(Path own) {
		try (SafeFiles.Held lock = lockIndex()) {
			if (lock == null) {
				Log.LOG.warn("The skin library is locked by another game; bringing the accounts together without it");
			}
			mergeAccountsLocked(own);
		}
	}

	private void mergeAccountsLocked(Path own) {
		Path accounts = base.resolve("accounts");
		if (!Files.isDirectory(accounts)) {
			return;
		}
		Path backup = SafeFiles.backupOf(index);
		if (!Files.isRegularFile(index) && Files.isRegularFile(backup)) {
			// The index went missing but its backup is there: start from the backup, never from nothing over it.
			try {
				Files.copy(backup, index);
			} catch (IOException e) {
				Log.LOG.warn("Could not bring back the skin library from its backup", e);
				return;
			}
		}
		boolean created = !Files.isRegularFile(index);
		try (var dirs = Files.list(accounts)) {
			List<SkinPreset> merged = new ArrayList<>();
			if (Files.isRegularFile(index)) {
				List<SkinPreset> read = parseIndex(index);
				if (read == null) {
					return; // loading it deals with a damaged index; nothing is written over it here
				}
				read.stream().filter(p -> p != null && validId(p.id)).forEach(merged::add);
			}
			java.util.Set<String> pictures = new java.util.HashSet<>();
			java.util.Set<String> ids = new java.util.HashSet<>();
			Path skins = root.resolve("skins");
			Files.createDirectories(skins);
			for (SkinPreset p : merged) {
				ids.add(p.id);
				Path png = skins.resolve(p.id + ".png");
				if (Files.isRegularFile(png)) {
					pictures.add(hash(Files.readAllBytes(png)));
				}
			}
			java.util.TreeSet<String> folders = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			readFolders(foldersFile, folders);
			int before = merged.size();
			List<Path> order = new ArrayList<>(dirs.sorted().toList());
			if (order.remove(own)) {
				order.add(0, own);
			}
			for (Path dir : order) {
				if (dir.equals(root) || !Files.isRegularFile(dir.resolve("presets.json"))) {
					continue;
				}
				List<SkinPreset> theirs = parseIndex(dir.resolve("presets.json"));
				if (theirs == null) {
					continue;
				}
				for (SkinPreset p : theirs) {
					Path png = p == null || !validId(p.id) ? null : dir.resolve("skins").resolve(p.id + ".png");
					if (png == null || !Files.isRegularFile(png) || !pictures.add(hash(Files.readAllBytes(png)))) {
						continue;
					}
					if (!ids.add(p.id)) {
						p.id = UUID.randomUUID().toString();
						ids.add(p.id);
					}
					Files.copy(png, skins.resolve(p.id + ".png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					merged.add(p);
				}
				readFolders(dir.resolve("folders.json"), folders);
			}
			if (!merged.isEmpty() && (merged.size() > before || !Files.isRegularFile(index))) {
				SafeFiles.writeKeepingBackup(index, GSON.toJson(merged));
				SafeFiles.write(foldersFile, GSON.toJson(new ArrayList<>(folders)));
				if (created) {
					for (String name : new String[] { "layout.json", "folder-order.json" }) {
						if (Files.isRegularFile(own.resolve(name)) && !Files.exists(root.resolve(name))) {
							Files.copy(own.resolve(name), root.resolve(name));
						}
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			Log.LOG.warn("Could not bring the accounts' libraries together", e);
		}
	}

	private static void readFolders(Path file, java.util.Collection<String> into) throws IOException {
		if (Files.isRegularFile(file)) {
			List<String> names = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<String>>() { }.getType());
			if (names != null) {
				names.stream().filter(n -> n != null && !n.isBlank()).forEach(into::add);
			}
		}
	}

	/** Copies the old single library (everything directly in the shared folder) into this account's, once. */
	private boolean adoptOldLibrary() {
		Path oldIndex = base.resolve("presets.json");
		if ("offline".equals(account) || Files.isRegularFile(index) || !Files.isRegularFile(oldIndex)
				|| Files.isDirectory(base.resolve("accounts"))) {
			return false;
		}
		try {
			Files.createDirectories(root.resolve("skins"));
			for (String name : new String[] { "presets.json", "folders.json", "folder-order.json", "layout.json" }) {
				Path from = base.resolve(name);
				if (Files.isRegularFile(from)) {
					Files.copy(from, root.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			}
			Path skins = base.resolve("skins");
			if (Files.isDirectory(skins)) {
				try (var files = Files.list(skins)) {
					for (Path png : (Iterable<Path>) files::iterator) {
						Files.copy(png, root.resolve("skins").resolve(png.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					}
				}
			}
			// Kept as a backup, but never adopted again.
			Files.move(oldIndex, base.resolve("presets.json.adopted"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			return true;
		} catch (IOException e) {
			Log.LOG.warn("Could not take over the old skin library", e);
			return false; // the account starts empty; the old files are still where they were
		}
	}

	private void loadState() {
		try {
			if (Files.isRegularFile(stateFile)) {
				State read = GSON.fromJson(Files.readString(stateFile, StandardCharsets.UTF_8), State.class);
				if (read != null) {
					state = read;
				}
			}
		} catch (Exception e) {
			Log.LOG.warn("Could not read {}", stateFile.getFileName(), e);
		}
		applyWorn();
	}

	private void saveState() {
		write(stateFile, state);
	}

	/** Writes one of the library's small files; a failure is logged and shown through {@link #writeFailed()}. */
	private void write(Path file, Object value) {
		if (blocked) {
			smallWriteFailed = true;
			return;
		}
		try {
			SafeFiles.write(file, GSON.toJson(value));
			smallWriteFailed = false;
		} catch (IOException e) {
			smallWriteFailed = true;
			Log.LOG.warn("Could not save {}", file.getFileName(), e);
		}
	}

	/** Did the last change fail to reach the disk (or could the library not be read, so that nothing may be written)? */
	public boolean writeFailed() {
		return indexWriteFailed || pending || smallWriteFailed || blocked;
	}

	private static boolean validId(String id) {
		return LibraryPaths.validId(id);
	}

	/** How many looks were brought back from a damaged library since the last call; 0 almost always. */
	public int takeRecovered() {
		int n = recovered;
		recovered = 0;
		return n;
	}

	/** The id of the look this account wears (as far as SkinSet knows), or null. */
	public String appliedId() {
		return state.applied;
	}

	public void setAppliedId(String id) {
		if (!java.util.Objects.equals(id, state.applied)) {
			state.applied = id;
			saveState();
		}
	}

	/** The look the account has an older picture of than SkinSet shows, or null. Kept across restarts. */
	public String staleId() {
		return state.stale;
	}

	public void setStaleId(String id) {
		if (!java.util.Objects.equals(id, state.stale)) {
			state.stale = id;
			saveState();
		}
	}

	/** The id of the look this account wore before the current one, or null. */
	public String previousId() {
		return state.previous;
	}

	public void setPreviousId(String id) {
		if (!java.util.Objects.equals(id, state.previous)) {
			state.previous = id;
			saveState();
		}
	}

	/** Stars or unstars looks; one write for all of them. */
	public void setFavorite(java.util.Collection<SkinPreset> looks, boolean favorite) {
		boolean changed = false;
		for (SkinPreset p : looks) {
			changed |= p.favorite != favorite;
			p.favorite = favorite;
		}
		if (changed) {
			save();
		}
	}

	/** Notes that this account put a look on just now, for the "recent" list. Written to the account's state only. */
	public void markWorn(SkinPreset p) {
		if (!presets.contains(p)) {
			return;
		}
		p.lastWorn = System.currentTimeMillis();
		if (state.worn == null) {
			state.worn = new java.util.HashMap<>();
		}
		state.worn.put(p.id, p.lastWorn);
		if (state.worn.size() > WORN_KEPT) {
			// Looks that are gone first, then the ones worn longest ago.
			state.worn.keySet().removeIf(id -> byId(id) == null);
			while (state.worn.size() > WORN_KEPT) {
				state.worn.remove(java.util.Collections.min(state.worn.entrySet(), java.util.Map.Entry.comparingByValue()).getKey());
			}
		}
		saveState();
	}

	/** The look selected when the screen was last closed, or null. */
	public String selectedId() {
		return state.selected;
	}

	public void setSelectedId(String id) {
		if (!java.util.Objects.equals(id, state.selected)) {
			state.selected = id;
			saveState();
		}
	}

	/** Moves this game folder's skins into the shared library (skipping ones already there), once. */
	private void migrate() {
		Path oldIndex = instanceRoot.resolve("presets.json");
		if (base.equals(instanceRoot) || !Files.isRegularFile(oldIndex)) {
			return;
		}
		try {
			Files.createDirectories(base.resolve("skins"));
			Path newIndex = base.resolve("presets.json");
			List<SkinPreset> shared = new ArrayList<>();
			if (Files.isRegularFile(newIndex)) {
				List<SkinPreset> read = GSON.fromJson(Files.readString(newIndex, StandardCharsets.UTF_8),
						new TypeToken<List<SkinPreset>>() { }.getType());
				if (read != null) {
					shared.addAll(read);
				}
			}
			java.util.Set<String> have = new java.util.HashSet<>();
			shared.forEach(p -> have.add(p.id));
			List<SkinPreset> old = GSON.fromJson(Files.readString(oldIndex, StandardCharsets.UTF_8),
					new TypeToken<List<SkinPreset>>() { }.getType());
			if (old != null) {
				for (SkinPreset p : old) {
					if (p == null || !validId(p.id)) {
						continue;
					}
					Path png = instanceRoot.resolve("skins").resolve(p.id + ".png");
					if (!have.contains(p.id) && Files.isRegularFile(png)) {
						Files.copy(png, base.resolve("skins").resolve(p.id + ".png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						shared.add(p);
					}
				}
			}
			Files.writeString(newIndex, GSON.toJson(shared), StandardCharsets.UTF_8);
			Path oldFolders = instanceRoot.resolve("folders.json");
			if (Files.isRegularFile(oldFolders)) {
				java.util.TreeSet<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
				for (Path f : new Path[] { oldFolders, base.resolve("folders.json") }) {
					if (Files.isRegularFile(f)) {
						List<String> list = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), new TypeToken<List<String>>() { }.getType());
						if (list != null) {
							names.addAll(list);
						}
					}
				}
				Files.writeString(base.resolve("folders.json"), GSON.toJson(new ArrayList<>(names)), StandardCharsets.UTF_8);
			}
			// Done: keep the old files as a backup, but never merge them again (a skin deleted later must stay deleted).
			Files.move(oldIndex, instanceRoot.resolve("presets.json.migrated"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			// A failed move leaves the old library where it was; the shared one starts from whatever was copied.
			Log.LOG.warn("Could not move this game folder's skins to the shared library", e);
		}
	}

	/** Re-reads the library if another game folder changed it since it was last read. Returns true when it did. */
	public boolean reloadIfChanged() {
		String now = currentAccount();
		if (!now.equals(account)) {
			useAccount(now); // another Minecraft account is in use: its own library
			return true;
		}
		if (pending) {
			return retrySave(0); // a save joins what the other game wrote; reloading would drop what is not written yet
		}
		try {
			long stamp = Files.isRegularFile(index) ? Files.getLastModifiedTime(index).toMillis() : 0;
			if (blocked || stamp != indexStamp) {
				reload();
				return true;
			}
		} catch (IOException e) {
			Log.LOG.warn("Could not check the skin library for changes", e);
		}
		return false;
	}

	/** One shared instance, so a late background import can never write into a stale copy. */
	public static PresetStore get() {
		return Holder.INSTANCE;
	}

	public Path folder() {
		return root;
	}

	/** The folder that holds every skin: the common library's pictures, or the accounts' libraries when each has its own. */
	public Path allSkinsFolder() {
		return perAccount ? base.resolve("accounts") : root.resolve("skins");
	}

	/** Re-reads the index and PNGs from disk (for people editing skins in an external program). */
	public void reload() {
		if (!retrySave(LOCK_WAIT_MS)) {
			return;
		}
		presets.clear();
		extraFolders.clear();
		folderOrder.clear();
		layout.clear();
		load();
		applyWorn();
	}

	// ---- Folders. A folder is a path of names joined by "/": "Anime/Girls" is the folder Girls inside Anime. ----

	public static String cleanPath(String text) {
		return LibraryPaths.cleanPath(text);
	}

	public static String parentOf(String path) {
		return LibraryPaths.parentOf(path);
	}

	public static String leafOf(String path) {
		return LibraryPaths.leafOf(path);
	}

	public static boolean within(String path, String ancestor) {
		return LibraryPaths.within(path, ancestor);
	}

	public static String relocated(String path, String from, String to) {
		return LibraryPaths.relocated(path, from, to);
	}

	/** Every folder, sorted: the empty ones made by hand, those some look is in, and all the folders around them. */
	public List<String> folders() {
		java.util.TreeSet<String> all = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		List<String> named = new ArrayList<>(extraFolders);
		for (SkinPreset p : presets) {
			if (p.folder != null && !p.folder.isBlank()) {
				named.add(p.folder);
			}
		}
		for (String path : named) {
			for (String at = path; at != null; at = parentOf(at)) {
				all.add(at);
			}
		}
		return new ArrayList<>(all);
	}

	/** The player's own folder order (full paths); folders not in it come after, alphabetically. */
	private final List<String> folderOrder = new ArrayList<>();
	private Path orderFile;

	private int orderOf(String path) {
		for (int i = 0; i < folderOrder.size(); i++) {
			if (folderOrder.get(i).equalsIgnoreCase(path)) {
				return i;
			}
		}
		return Integer.MAX_VALUE;
	}

	/** The folders directly inside {@code parent} (null = the top level), as full paths, in the player's order. */
	public List<String> childFolders(String parent) {
		List<String> out = new ArrayList<>();
		for (String f : folders()) {
			String up = parentOf(f);
			if (parent == null ? up == null : parent.equalsIgnoreCase(up)) {
				out.add(f);
			}
		}
		out.sort(java.util.Comparator.comparingInt(this::orderOf)); // stable: ties stay alphabetical
		return out;
	}

	// ---- One shared order for the folders and the skins of a folder, so they can be mixed. ----

	/** Per folder ("" = the top level): the keys of what it holds in the player's order ("f:path" for folders, "s:id" for skins). */
	private final java.util.Map<String, List<String>> layout = new java.util.LinkedHashMap<>();
	private Path layoutFile;

	public static String skinKey(SkinPreset p) {
		return "s:" + p.id;
	}

	public static String folderKey(String path) {
		return "f:" + path;
	}

	private List<String> savedLayout(String parent) {
		for (java.util.Map.Entry<String, List<String>> e : layout.entrySet()) {
			if (e.getKey().equalsIgnoreCase(parent == null ? "" : parent)) {
				return e.getValue();
			}
		}
		return List.of();
	}

	/**
	 * What a folder holds (null = the top level), folders and skins mixed, in the player's order. Anything the order
	 * does not mention yet (new or just moved in) comes after, folders first.
	 */
	public List<String> levelKeys(String parent) {
		List<String> current = new ArrayList<>();
		for (String f : childFolders(parent)) {
			current.add(folderKey(f));
		}
		for (SkinPreset p : presets) {
			if (parent == null ? p.folder == null || p.folder.isBlank() : parent.equalsIgnoreCase(p.folder)) {
				current.add(skinKey(p));
			}
		}
		List<String> out = new ArrayList<>();
		for (String saved : savedLayout(parent)) {
			for (String c : current) {
				if (c.equalsIgnoreCase(saved) && !out.contains(c)) {
					out.add(c);
				}
			}
		}
		for (String c : current) {
			if (!out.contains(c)) {
				out.add(c);
			}
		}
		return out;
	}

	/** Puts the items {@code keys} of a folder before (or after) the item {@code target}, keeping their own order. */
	public void moveInLevel(String parent, java.util.Collection<String> keys, String target, boolean after) {
		List<String> order = levelKeys(parent);
		List<String> block = new ArrayList<>();
		for (String k : order) {
			if (keys.contains(k)) {
				block.add(k);
			}
		}
		if (block.isEmpty() || block.contains(target) || !order.contains(target)) {
			return;
		}
		order.removeAll(block);
		order.addAll(order.indexOf(target) + (after ? 1 : 0), block);
		layout.keySet().removeIf(k -> k.equalsIgnoreCase(parent == null ? "" : parent));
		layout.put(parent == null ? "" : parent, order);
		saveLayout();
	}

	/** The order wanted for what one folder holds (null = the top level), as keys. */
	public record LevelOrder(String parent, List<String> keys) {
	}

	/**
	 * Puts the keys of each wanted order one right after the other, folder by folder: at least one folder, then more while
	 * {@code more} says so. All of it is one write. Returns how many of {@code orders} were done.
	 */
	public int arrangeLevels(List<LevelOrder> orders, java.util.function.BooleanSupplier more) {
		boolean changed = false;
		int done = 0;
		while (done < orders.size() && (done == 0 || more.getAsBoolean())) {
			String parent = orders.get(done).parent();
			List<String> order = levelKeys(parent);
			if (LibraryPaths.arrange(order, orders.get(done).keys())) {
				layout.keySet().removeIf(k -> k.equalsIgnoreCase(parent == null ? "" : parent));
				layout.put(parent == null ? "" : parent, order);
				changed = true;
			}
			done++;
		}
		if (changed) {
			saveLayout();
		}
		return done;
	}

	private void saveLayout() {
		try (SafeFiles.Held lock = lockIndex()) {
			saveLayoutLocked();
		}
	}

	private void saveLayoutLocked() {
		if (!blocked && layoutFile != null && stampOf(layoutFile) != layoutStamp && Files.isRegularFile(layoutFile)) {
			try {
				java.util.Map<String, List<String>> disk = GSON.fromJson(Files.readString(layoutFile, StandardCharsets.UTF_8),
						new TypeToken<java.util.LinkedHashMap<String, List<String>>>() { }.getType());
				if (disk != null) {
					disk.forEach((k, v) -> {
						if (k != null && v != null && !layoutSeen.contains(k) && !layout.containsKey(k)) {
							layout.put(k, new ArrayList<>(v)); // a folder's order another game made: ours wins where both have one
						}
					});
				}
			} catch (Exception e) {
				Log.LOG.warn("Could not join the changes of another game to {}", layoutFile.getFileName(), e);
			}
		}
		write(layoutFile, layout);
		layoutSeen = new java.util.HashSet<>(layout.keySet());
		layoutStamp = stampOf(layoutFile);
	}

	/** Follows a folder that moved: the orders of its folder and of the folders around it are renamed with it. */
	private void relocateLayout(String from, String to) {
		java.util.Map<String, List<String>> moved = new java.util.LinkedHashMap<>();
		for (java.util.Map.Entry<String, List<String>> e : layout.entrySet()) {
			String parent = e.getKey().isEmpty() ? "" : relocated(e.getKey(), from, to);
			if (parent == null) {
				continue; // the folder itself went away; what it held moves up and joins the end of the order
			}
			List<String> keys = moved.computeIfAbsent(parent, k -> new ArrayList<>());
			for (String key : e.getValue()) {
				String fixed = key;
				if (key.startsWith("f:")) {
					String path = relocated(key.substring(2), from, to);
					fixed = path == null ? null : folderKey(path);
				}
				if (fixed != null && keys.stream().noneMatch(fixed::equalsIgnoreCase)) {
					keys.add(fixed);
				}
			}
		}
		layout.clear();
		layout.putAll(moved);
		saveLayout();
	}

	private void saveOrder() {
		write(orderFile, folderOrder);
	}

	/** How many looks are in a folder, counting the ones in the folders inside it. */
	public int countIn(String folder) {
		int n = 0;
		for (SkinPreset p : presets) {
			if (within(p.folder, folder)) {
				n++;
			}
		}
		return n;
	}

	/** Up to {@code max} looks to show on a folder's card: its own first, then those of the folders inside it. */
	public List<SkinPreset> previewLooks(String folder, int max) {
		List<SkinPreset> out = new ArrayList<>();
		for (SkinPreset p : presets) {
			if (out.size() < max && folder.equalsIgnoreCase(p.folder)) {
				out.add(p);
			}
		}
		for (SkinPreset p : presets) {
			if (out.size() < max && !out.contains(p) && within(p.folder, folder)) {
				out.add(p);
			}
		}
		return out;
	}

	/** Makes a folder from a typed path ("Anime/Girls" makes both levels); returns its stored path, or null for a blank one. */
	public String createFolder(String name) {
		String n = cleanPath(name);
		if (n == null) {
			return null;
		}
		for (String f : folders()) {
			if (f.equalsIgnoreCase(n)) {
				return f;
			}
		}
		extraFolders.add(n);
		saveFolders();
		return n;
	}

	/** Makes many folders from typed paths with one write; blank ones and those that are there already are left out. */
	public void createFolders(List<String> names) {
		java.util.TreeSet<String> have = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		have.addAll(folders());
		boolean changed = false;
		for (String name : names) {
			String n = cleanPath(name);
			if (n != null && have.add(n)) {
				extraFolders.add(n);
				changed = true;
			}
		}
		if (changed) {
			saveFolders();
		}
	}

	/**
	 * Moves the folder {@code from} (with everything in it) to {@code to}; null as {@code to} means "no folder", which
	 * dissolves it: its looks and inner folders go up where it was. Folders of the same name merge.
	 */
	private void relocate(String from, String to) {
		java.util.TreeSet<String> folders = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (String f : extraFolders) {
			String moved = relocated(f, from, to);
			if (moved != null) {
				folders.add(moved);
			}
		}
		if (to != null) {
			folders.add(to);
		}
		extraFolders.clear();
		extraFolders.addAll(folders);
		for (SkinPreset p : presets) {
			p.folder = relocated(p.folder, from, to);
		}
		List<String> order = new ArrayList<>();
		for (String f : folderOrder) {
			String moved = relocated(f, from, to);
			if (moved != null && order.stream().noneMatch(moved::equalsIgnoreCase)) {
				order.add(moved);
			}
		}
		folderOrder.clear();
		folderOrder.addAll(order);
		relocateLayout(from, to);
		saveOrder();
		saveFolders();
		save();
	}

	/** Deletes a folder; its looks and the folders inside it move up to the folder around it. */
	public void deleteFolder(String path) {
		relocate(path, parentOf(path));
	}

	/** Gives a folder a new last name (inside the same folder); returns its new path, or null for a blank name. */
	public String renameFolder(String path, String newName) {
		String leaf = cleanPath(newName == null ? null : newName.replace('/', '-'));
		if (leaf == null) {
			return null;
		}
		String up = parentOf(path);
		String to = up == null ? leaf : up + "/" + leaf;
		if (!to.equals(path)) {
			relocate(path, to);
		}
		return to;
	}

	/** Moves a folder into another one (null = the top level). False when that would put it inside itself or nothing changes. */
	public boolean moveFolder(String path, String into) {
		if (within(into, path) || (into == null ? parentOf(path) == null : into.equalsIgnoreCase(parentOf(path)))) {
			return false;
		}
		String leaf = leafOf(path);
		relocate(path, into == null ? leaf : into + "/" + leaf);
		return true;
	}

	/** Renames a tag on every look that has it (merging when the new name is already there). */
	public void renameTag(String oldTag, String newTag) {
		for (SkinPreset p : presets) {
			if (p.tags != null && p.tags.contains(oldTag)) {
				java.util.LinkedHashSet<String> now = new java.util.LinkedHashSet<>();
				for (String t : p.tags) {
					now.add(t.equals(oldTag) ? newTag : t);
				}
				p.tags = new ArrayList<>(now);
			}
		}
		save();
	}

	/** Takes a tag off every look. */
	public void deleteTag(String tag) {
		for (SkinPreset p : presets) {
			if (p.tags != null && p.tags.remove(tag) && p.tags.isEmpty()) {
				p.tags = null;
			}
		}
		save();
	}

	/** Puts looks into a folder (created when new); a null folder means the top level. */
	public void move(java.util.Collection<SkinPreset> looks, String folder) {
		String target = folder == null ? null : createFolder(folder);
		for (SkinPreset p : looks) {
			p.folder = target;
		}
		save();
	}

	/** Every tag in the library with the number of looks that have it, sorted by name. */
	public java.util.SortedMap<String, Integer> allTags() {
		java.util.TreeMap<String, Integer> out = new java.util.TreeMap<>();
		for (SkinPreset p : presets) {
			if (p.tags != null) {
				for (String t : p.tags) {
					out.merge(t, 1, Integer::sum);
				}
			}
		}
		return out;
	}

	public String hashOf(SkinPreset p) {
		if (p.hash == null) {
			try {
				p.hash = hash(read(p));
			} catch (IOException e) {
				return "";
			}
		}
		return p.hash;
	}

	/** Another look with exactly the same skin picture, or null. */
	public SkinPreset duplicateOf(SkinPreset p) {
		String h = hashOf(p);
		for (SkinPreset other : presets) {
			if (other != p && !h.isEmpty() && h.equals(hashOf(other))) {
				return other;
			}
		}
		return null;
	}

	/** Ids of every look that shares its skin picture with another one. */
	public java.util.Set<String> duplicateIds() {
		java.util.Map<String, List<SkinPreset>> byHash = new java.util.HashMap<>();
		for (SkinPreset p : presets) {
			String h = hashOf(p);
			if (!h.isEmpty()) {
				byHash.computeIfAbsent(h, k -> new ArrayList<>()).add(p);
			}
		}
		java.util.Set<String> out = new java.util.HashSet<>();
		for (List<SkinPreset> group : byHash.values()) {
			if (group.size() > 1) {
				group.forEach(p -> out.add(p.id));
			}
		}
		return out;
	}

	private long layoutStamp;
	private long foldersStamp;
	/** The keys of the layout and the names of the folders as last read or written: what is not in them is new on the disk. */
	private java.util.Set<String> layoutSeen = new java.util.HashSet<>();
	private java.util.Set<String> foldersSeen = new java.util.HashSet<>();

	private static long stampOf(Path file) {
		try {
			return file != null && Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : 0;
		} catch (IOException e) {
			return 0;
		}
	}

	private void rememberSmallFiles() {
		layoutStamp = stampOf(layoutFile);
		foldersStamp = stampOf(foldersFile);
		layoutSeen = new java.util.HashSet<>(layout.keySet());
		foldersSeen = new java.util.HashSet<>(extraFolders);
	}

	private void saveFolders() {
		try (SafeFiles.Held lock = lockIndex()) {
			saveFoldersLocked();
		}
	}

	private void saveFoldersLocked() {
		if (!blocked && stampOf(foldersFile) != foldersStamp && Files.isRegularFile(foldersFile)) {
			try {
				List<String> disk = GSON.fromJson(Files.readString(foldersFile, StandardCharsets.UTF_8),
						new TypeToken<List<String>>() { }.getType());
				if (disk != null) {
					disk.stream().filter(n -> n != null && !n.isBlank() && !foldersSeen.contains(n)).forEach(extraFolders::add);
				}
			} catch (Exception e) {
				Log.LOG.warn("Could not join the changes of another game to {}", foldersFile.getFileName(), e);
			}
		}
		write(foldersFile, new ArrayList<>(extraFolders));
		foldersSeen = new java.util.HashSet<>(extraFolders);
		foldersStamp = stampOf(foldersFile);
	}

	/** Puts a deleted preset back (undo). */
	public void restore(SkinPreset p, byte[] png, int index) {
		try {
			SafeFiles.writeBytes(fileOf(p), png);
		} catch (IOException e) {
			indexWriteFailed = true;
			Log.LOG.warn("Could not restore the picture of look {}", p.id, e);
			return;
		}
		presets.add(Math.max(0, Math.min(index, presets.size())), p);
		save();
	}

	public SkinPreset byId(String id) {
		for (SkinPreset p : presets) {
			if (p.id.equals(id)) {
				return p;
			}
		}
		return null;
	}

	public List<SkinPreset> all() {
		return presets;
	}

	public Path fileOf(SkinPreset p) {
		return root.resolve("skins").resolve(p.id + ".png");
	}

	public byte[] read(SkinPreset p) throws IOException {
		return Files.readAllBytes(fileOf(p));
	}

	/** Adds a look. A null model means "work it out from the pixels". Call on the render thread. */
	public SkinPreset add(String name, String model, byte[] png) throws SkinException {
		SkinPreset p = create(name, model, SkinImages.normalize(png));
		save();
		return p;
	}

	/** A skin already checked off the render thread and ready to join the library. A null model means "from the pixels". */
	public record Incoming(String name, String model, SkinImages.Normalized skin) {
	}

	/** Adds many looks with one write of the index. Call on the render thread. */
	public List<SkinPreset> addAll(List<Incoming> skins) throws SkinException {
		return addAll(skins, (p, i) -> {
		});
	}

	/**
	 * As {@link #addAll(List)}; {@code dress} gets each look made, with its place in {@code skins}, before the index is
	 * written. When a later one fails, the looks already made stay in the library as they were dressed.
	 */
	public List<SkinPreset> addAll(List<Incoming> skins, java.util.function.ObjIntConsumer<SkinPreset> dress) throws SkinException {
		List<SkinPreset> made = new ArrayList<>();
		try {
			for (Incoming s : skins) {
				SkinPreset p = create(s.name(), s.model(), s.skin());
				dress.accept(p, made.size());
				made.add(p);
			}
		} finally {
			if (!made.isEmpty()) {
				save();
			}
		}
		return made;
	}

	private SkinPreset create(String name, String model, SkinImages.Normalized n) throws SkinException {
		SkinPreset p = new SkinPreset(UUID.randomUUID().toString(), name, model != null ? model : n.slimGuess() ? "slim" : "wide");
		try {
			SafeFiles.writeBytes(fileOf(p), n.png());
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
		p.hash = hash(n.png());
		presets.add(p);
		return p;
	}

	/** A copy of a look with its own PNG. */
	public SkinPreset duplicate(SkinPreset p, String name) throws SkinException {
		try {
			SkinPreset copy = add(name, p.model, read(p));
			copy.cape = p.cape;
			copy.tags = p.tags == null ? null : new ArrayList<>(p.tags);
			copy.folder = p.folder;
			copy.layersOn = p.layersOn == null ? null : new ArrayList<>(p.layersOn);
			// The copy stands right after its original, not at the very end of the library.
			presets.remove(copy);
			presets.add(presets.indexOf(p) + 1, copy);
			save();
			moveInLevel(p.folder == null || p.folder.isBlank() ? null : p.folder, java.util.List.of(skinKey(copy)), skinKey(p), true);
			return copy;
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
	}

	/**
	 * A look that follows a file takes the file's new picture. Only the picture is written (all at once, so that nobody
	 * reads half of it); the library's index is not rewritten, because nothing in it changes and another game that
	 * shares the library may have changed it meanwhile.
	 */
	public void replacePicture(SkinPreset p, byte[] png) throws SkinException {
		SkinImages.Normalized n = SkinImages.normalize(png);
		try {
			SafeFiles.writeBytes(fileOf(p), n.png());
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
		p.hash = null;
	}

	/** Swaps the skin image of a look (editor: change skin). A null model means detect. */
	public void replaceSkin(SkinPreset p, byte[] png, String model) throws SkinException {
		SkinImages.Normalized n = SkinImages.normalize(png);
		try {
			SafeFiles.writeBytes(fileOf(p), n.png());
		} catch (IOException e) {
			throw new SkinException("skinset.error.io", e);
		}
		p.model = model != null ? model : n.slimGuess() ? "slim" : "wide";
		p.hash = null;
		save();
	}

	/**
	 * SHA-256 of every stored skin, to tell new from already-have-it when importing. Works from {@link #snapshot()}, so it
	 * may run on a background thread.
	 */
	public java.util.Set<String> hashes() {
		java.util.Set<String> out = new java.util.HashSet<>();
		for (Snap s : snapshot()) {
			try {
				out.add(hashOf(s));
			} catch (IOException e) {
				Log.LOG.warn("Could not read the picture of look {}", s.id(), e);
			}
		}
		return out;
	}

	/** The id of a look whose picture has this hash, or null. Works from {@link #snapshot()}: for background threads. */
	public String idWithHash(String hash) {
		for (Snap s : snapshot()) {
			try {
				if (hash.equals(hashOf(s))) {
					return s.id();
				}
			} catch (IOException e) {
				Log.LOG.warn("Could not read the picture of look {}", s.id(), e);
			}
		}
		return null;
	}

	/** The hash of a picture, remembered while the file stays as it is (same size and date). */
	private String hashOf(Snap s) throws IOException {
		String key = s.id() + ":" + Files.size(s.file()) + ":" + Files.getLastModifiedTime(s.file()).toMillis();
		String h = hashCache.get(key);
		if (h == null) {
			h = hash(Files.readAllBytes(s.file()));
			hashCache.put(key, h);
		}
		return h;
	}

	public static String hash(byte[] data) {
		try {
			return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	public void remove(SkinPreset p) {
		presets.remove(p);
		save();
		if (writeFailed()) {
			return; // the index may still name this look: its picture stays until a save goes through
		}
		try {
			Files.deleteIfExists(fileOf(p));
		} catch (IOException e) {
			Log.LOG.warn("Could not delete the picture of look {}", p.id, e);
		}
	}

	/**
	 * Writes the index, joined with what another game wrote meanwhile. Without the lock nothing is written: the changes
	 * stay pending (see {@link PendingSaves}) and {@link #writeFailed()} says so until a later save goes through.
	 */
	public void save() {
		save(LOCK_WAIT_MS);
	}

	private void save(long waitMs) {
		if (blocked) {
			indexWriteFailed = true;
			return;
		}
		try (SafeFiles.Held lock = lockIndex(waitMs)) {
			if (lock == null) {
				if (!pending) {
					Log.LOG.warn("The skin library is locked by another game; it will be saved later");
				}
				keepPending();
				return;
			}
			mergeDiskChanges();
			List<SkinPreset> all = new ArrayList<>(presets);
			all.addAll(unavailable);
			SafeFiles.writeKeepingBackup(index, GSON.toJson(all));
			indexStamp = Files.getLastModifiedTime(index).toMillis();
			indexWriteFailed = false;
			pending = false;
			rememberBaseline();
		} catch (IOException e) {
			if (!pending) {
				Log.LOG.warn("Could not save the skin library", e);
			}
			keepPending();
		} finally {
			publish();
		}
	}

	private void keepPending() {
		indexWriteFailed = true;
		pending = true;
		PendingSaves.add(retry);
	}

	/** Tries to write what is pending; true when nothing is left. */
	private boolean retrySave(long waitMs) {
		if (pending) {
			save(waitMs);
		}
		return !pending;
	}

	/** The index's lock shared by all running games, or null when it was not free within the wait. */
	private SafeFiles.Held lockIndex(long waitMs) {
		return SafeFiles.lock(index.resolveSibling(index.getFileName() + ".lock"), waitMs);
	}

	private SafeFiles.Held lockIndex() {
		return lockIndex(LOCK_WAIT_MS);
	}

	/** What each look looked like when this game last read or wrote the index: id to its JSON. */
	private final java.util.Map<String, String> baseline = new java.util.HashMap<>();

	private void rememberBaseline() {
		baseline.clear();
		for (SkinPreset p : presets) {
			baseline.put(p.id, GSON.toJson(p));
		}
		for (SkinPreset p : unavailable) {
			baseline.put(p.id, GSON.toJson(p));
		}
	}

	/** If another game wrote the index since this one read it, joins its changes with ours (see {@link LibraryMerge}). */
	private void mergeDiskChanges() throws IOException {
		long stamp = Files.isRegularFile(index) ? Files.getLastModifiedTime(index).toMillis() : 0;
		if (stamp == 0 || stamp == indexStamp) {
			return;
		}
		List<SkinPreset> disk = parseIndex(index);
		if (disk == null) {
			return; // damaged: not merged, and the backup keeps what was there
		}
		List<SkinPreset> memory = new ArrayList<>(presets);
		memory.addAll(unavailable);
		java.util.Set<String> changed = new java.util.HashSet<>();
		java.util.Set<String> present = new java.util.HashSet<>();
		for (SkinPreset p : memory) {
			present.add(p.id);
			if (!GSON.toJson(p).equals(baseline.get(p.id))) {
				changed.add(p.id);
			}
		}
		java.util.Set<String> removed = new java.util.HashSet<>(baseline.keySet());
		removed.removeAll(present);
		java.util.Map<String, SkinPreset> have = new java.util.HashMap<>();
		memory.forEach(p -> have.put(p.id, p));
		List<SkinPreset> merged = LibraryMerge.merge(disk, memory, removed, changed);
		presets.clear();
		unavailable.clear();
		for (SkinPreset p : merged) {
			if (p == null || !validId(p.id)) {
				continue;
			}
			SkinPreset mine = have.get(p.id);
			if (mine != null && mine != p) {
				copyFields(p, mine); // the look objects the screens hold stay the same
				p = mine;
			}
			if (p.name == null) {
				p.name = "Skin " + p.id.substring(0, 8);
			}
			(Files.isRegularFile(fileOf(p)) ? presets : unavailable).add(p);
		}
		applyWorn();
	}

	private static void copyFields(SkinPreset from, SkinPreset to) {
		to.name = from.name;
		to.model = from.model;
		to.cape = from.cape;
		to.layersOn = from.layersOn;
		to.tags = from.tags;
		to.folder = from.folder;
		to.favorite = from.favorite;
		to.watchPath = from.watchPath;
	}

	/** What a background thread may know of a look: its id and where its picture is. */
	public record Snap(String id, Path file) {
	}

	private volatile List<Snap> published = List.of();
	private static final int HASH_CACHE_MAX = 2048;
	/** Picture hashes by id, size and date; beyond {@link #HASH_CACHE_MAX} the least recently used go. Used from several threads. */
	private final java.util.Map<String, String> hashCache = java.util.Collections.synchronizedMap(
			new java.util.LinkedHashMap<String, String>(256, 0.75f, true) {
				@Override
				protected boolean removeEldestEntry(java.util.Map.Entry<String, String> eldest) {
					return size() > HASH_CACHE_MAX;
				}
			});

	/** Called on the render thread whenever the list of looks may have changed: an immutable copy for background threads. */
	private void publish() {
		List<Snap> out = new ArrayList<>(presets.size());
		for (SkinPreset p : presets) {
			out.add(new Snap(p.id, fileOf(p)));
		}
		published = List.copyOf(out);
	}

	/** The looks as of the last change, safe to read from any thread. */
	public List<Snap> snapshot() {
		return published;
	}

	private void load() {
		try {
			indexStamp = Files.isRegularFile(index) ? Files.getLastModifiedTime(index).toMillis() : 0;
		} catch (IOException e) {
			Log.LOG.warn("Could not read the date of the skin library", e);
		}
		if (Files.isRegularFile(layoutFile)) {
			try {
				java.util.Map<String, List<String>> read = GSON.fromJson(Files.readString(layoutFile, StandardCharsets.UTF_8),
						new TypeToken<java.util.LinkedHashMap<String, List<String>>>() { }.getType());
				if (read != null) {
					read.forEach((k, v) -> {
						if (k != null && v != null) {
							layout.put(k, new ArrayList<>(v));
						}
					});
				}
			} catch (Exception e) {
				Log.LOG.warn("Could not read {}", layoutFile.getFileName(), e);
			}
		}
		if (Files.isRegularFile(orderFile)) {
			try {
				List<String> names = GSON.fromJson(Files.readString(orderFile, StandardCharsets.UTF_8),
						new TypeToken<List<String>>() { }.getType());
				if (names != null) {
					names.stream().filter(n -> n != null && !n.isBlank()).forEach(folderOrder::add);
				}
			} catch (Exception e) {
				Log.LOG.warn("Could not read {}", orderFile.getFileName(), e);
			}
		}
		if (Files.isRegularFile(foldersFile)) {
			try {
				List<String> names = GSON.fromJson(Files.readString(foldersFile, StandardCharsets.UTF_8),
						new TypeToken<List<String>>() { }.getType());
				if (names != null) {
					names.stream().filter(n -> n != null && !n.isBlank()).forEach(extraFolders::add);
				}
			} catch (Exception e) {
				Log.LOG.warn("Could not read {}", foldersFile.getFileName(), e);
			}
		}
		baseline.clear();
		loadIndex();
		if (!pending) { // a recovered list that is not written yet counts as changed here
			rememberBaseline();
		}
		rememberSmallFiles();
		publish();
	}

	/**
	 * Reads the list of looks. A damaged index never stops the game and is never written over: it is moved aside and the
	 * looks come from the backup, or else from the pictures. An index that cannot be read at all just blocks saving.
	 */
	private void loadIndex() {
		blocked = false;
		unavailable.clear();
		List<SkinPreset> read = null;
		if (Files.isRegularFile(index)) {
			try {
				read = parseIndex(index);
			} catch (IOException e) {
				blocked = true;
				Log.LOG.warn("The skin library cannot be read now; nothing will be saved until it can", e);
				return;
			}
			if (read == null) {
				Log.LOG.warn("The skin library index is damaged; it is kept as {}.broken", index.getFileName());
				SafeFiles.quarantine(index);
			}
		}
		boolean restored = false;
		if (read == null) {
			read = readBackup();
			restored = read != null;
		}
		if (read != null) {
			for (SkinPreset p : read) {
				if (p != null && validId(p.id)) {
					if (p.name == null) {
						p.name = "Skin " + p.id.substring(0, 8);
					}
					(Files.isRegularFile(fileOf(p)) ? presets : unavailable).add(p);
				}
			}
		}
		if (read == null) {
			adoptPictures();
			restored = !presets.isEmpty();
		}
		if (restored) {
			recovered = presets.size();
			save();
		}
	}

	/** The looks in an index file, or null when its contents are damaged. Throws only when it cannot be read at all. */
	private static List<SkinPreset> parseIndex(Path file) throws IOException {
		try {
			return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<SkinPreset>>() { }.getType());
		} catch (java.nio.charset.CharacterCodingException | RuntimeException e) {
			return null;
		}
	}

	private List<SkinPreset> readBackup() {
		Path backup = SafeFiles.backupOf(index);
		if (!Files.isRegularFile(backup)) {
			return null;
		}
		try {
			return parseIndex(backup);
		} catch (IOException e) {
			Log.LOG.warn("Could not read the backup of the skin library", e);
			return null;
		}
	}

	/** Rebuilds the list from the pictures when neither the index nor its backup could give one. */
	private void adoptPictures() {
		Path skins = root.resolve("skins");
		if (!Files.isDirectory(skins)) {
			return;
		}
		try (var files = Files.list(skins)) {
			for (Path png : (Iterable<Path>) files.sorted()::iterator) {
				String file = png.getFileName().toString();
				String id = file.endsWith(".png") ? file.substring(0, file.length() - 4) : "";
				if (!validId(id)) {
					continue;
				}
				try {
					boolean slim = SkinImages.normalize(Files.readAllBytes(png)).slimGuess();
					presets.add(new SkinPreset(id, "Skin " + id.substring(0, 8), slim ? "slim" : "wide"));
				} catch (SkinException | IOException e) {
					Log.LOG.warn("Could not bring back {}", file, e);
				}
			}
		} catch (IOException e) {
			Log.LOG.warn("Could not look through the skin pictures", e);
		}
	}
}
