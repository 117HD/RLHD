package rs117.hd.scene;

import com.google.gson.TypeAdapter;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import rs117.hd.HdPlugin;
import rs117.hd.utils.FileWatcher;
import rs117.hd.utils.GsonUtils;
import rs117.hd.utils.Props;
import rs117.hd.utils.ResourcePath;

import static rs117.hd.utils.ResourcePath.path;

@Slf4j
@Singleton
public class GamevalManager {
	private static final ResourcePath GAMEVAL_PATH = Props
		.getFile("rlhd.gameval-path", () -> path(GamevalManager.class, "gamevals.json"));

	private static final String NPC_KEY = "npcs";
	private static final String OBJECT_KEY = "objects";
	private static final String ANIM_KEY = "anims";
	private static final String SPOTANIM_KEY = "spotanims";
	private static final String VARBIT_KEY = "varbits";
	private static final String VARP_KEY = "varps";

	@Inject
	private HdPlugin plugin;

	private FileWatcher.UnregisterCallback fileWatcher;

	private final HashSet<Handle> handles = new HashSet<>();
	private long clearTime = 0;

	private static final Object LOCK = new Object();
	private static final Map<String, Map<String, Integer>> EMPTY_GAMEVALS = Map.of(
		NPC_KEY, Collections.emptyMap(),
		OBJECT_KEY, Collections.emptyMap(),
		ANIM_KEY, Collections.emptyMap(),
		SPOTANIM_KEY, Collections.emptyMap(),
		VARBIT_KEY, Collections.emptyMap(),
		VARP_KEY, Collections.emptyMap()
	);
	private static volatile Map<String, Map<String, Integer>> GAMEVALS = EMPTY_GAMEVALS;

	public void startUp() throws IOException {
		fileWatcher = GAMEVAL_PATH.watch((path, first) -> loadGamevals());
	}

	public void shutDown() {
		if (fileWatcher != null)
			fileWatcher.unregister();
		fileWatcher = null;
		synchronized (LOCK) {
			GAMEVALS = EMPTY_GAMEVALS;
			clearTime = 0;
		}
	}

	public void update() {
		synchronized (LOCK) {
			if (!handles.isEmpty() || clearTime == 0 || System.currentTimeMillis() < clearTime)
				return;

			log.debug("Clearing gameval mappings");
			GAMEVALS = EMPTY_GAMEVALS;
			clearTime = 0;
		}
	}

	private void loadGamevals() {
		synchronized (LOCK) {
			try (var reader = GAMEVAL_PATH.toReader()) {
				Map<String, Map<String, Integer>> gamevals = plugin.getGson()
					.fromJson(reader, new TypeToken<Map<String, Map<String, Integer>>>() {}.getType());
				var snapshot = new HashMap<>(EMPTY_GAMEVALS);
				snapshot.replaceAll((k, v) -> Map.copyOf(gamevals.getOrDefault(k, Collections.emptyMap())));
				GAMEVALS = Map.copyOf(snapshot);
				queueClearIfUnused();
				log.debug("Loaded gameval mappings");
			} catch (IOException ex) {
				log.error("Failed to load gamevals:", ex);
			}
		}
	}

	private void queueClearIfUnused() {
		clearTime = handles.isEmpty() ? System.currentTimeMillis() + 10000 : 0;
	}

	public Handle obtainHandle() {
		synchronized (LOCK) {
			if (GAMEVALS == EMPTY_GAMEVALS)
				loadGamevals();
			Handle handle = new Handle(GAMEVALS);
			handles.add(handle);
			clearTime = 0;
			return handle;
		}
	}

	private static String getName(Map<String, Map<String, Integer>> snapshot, String key, int id) {
		if (snapshot == EMPTY_GAMEVALS)
			log.warn("Gamevals not loaded yet, will fail to resolve name.");

		for (var entry : snapshot.get(key).entrySet())
			if (entry.getValue() == id)
				return entry.getKey();

		return null;
	}

	@Slf4j
	@RequiredArgsConstructor
	private abstract static class GamevalAdapter extends TypeAdapter<HashSet<Integer>> {
		private final String key;

		@Override
		public HashSet<Integer> read(JsonReader in) throws IOException {
			var snapshot = GAMEVALS;
			var map = snapshot.get(key);
			HashSet<Integer> result = new HashSet<>();

			in.beginArray();
			while (in.hasNext()) {
				var type = in.peek();
				switch (type) {
					case NUMBER: {
						int id = in.nextInt();
						if (id != -1)
							log.debug("Adding raw {} ID: {} at {}. Should be replaced with a gameval.", key, id, GsonUtils.location(in));
						result.add(id);
						break;
					}
					case STRING:
						String name = in.nextString();
						Integer id = map.get(name);
						if (id == null) {
							String suggestion = "";
							for (var gamevalMapEntry : snapshot.entrySet()) {
								if (gamevalMapEntry.getValue().get(name) != null) {
									suggestion = String.format(", did you mean to match %s?", gamevalMapEntry.getKey());
									break;
								}
							}
							log.error("Missing {} gameval: {}{} at {}", key, name, suggestion, GsonUtils.location(in), new Throwable());
						} else {
							result.add(id);
						}
						break;
					case NULL:
						in.nextNull();
						break;
					default:
						in.skipValue();
						log.error("Unexpected {} gameval type: {} at {}", key, type, GsonUtils.location(in), new Throwable());
						break;
				}
			}
			in.endArray();

			return result;
		}

		@Override
		public void write(JsonWriter out, HashSet<Integer> ids) throws IOException {
			var remainingIds = new ArrayList<>(ids);
			var map = GAMEVALS.get(key);
			var names = map.entrySet().stream()
				.filter(e -> remainingIds.remove(e.getValue()))
				.map(Map.Entry::getKey)
				.sorted()
				.toArray(String[]::new);

			if (!remainingIds.isEmpty()) {
				remainingIds.sort(Integer::compareTo);
				log.warn(
					"Exporting IDs with no corresponding gamevals: {}", remainingIds.stream()
						.filter(i -> i != -1)
						.map(Object::toString)
						.collect(Collectors.joining(", "))
				);
			}

			out.beginArray();
			for (var id : remainingIds)
				out.value(id);
			for (var name : names)
				out.value(name);
			out.endArray();
		}
	}

	public static class NpcAdapter extends GamevalAdapter {
		public NpcAdapter() {
			super(NPC_KEY);
		}
	}

	public static class ObjectAdapter extends GamevalAdapter {
		public ObjectAdapter() {
			super(OBJECT_KEY);
		}
	}

	public static class AnimationAdapter extends GamevalAdapter {
		public AnimationAdapter() {
			super(ANIM_KEY);
		}
	}

	public static class SpotanimAdapter extends GamevalAdapter {
		public SpotanimAdapter() {
			super(SPOTANIM_KEY);
		}
	}

	public static class VarbitAdapter extends GamevalAdapter {
		public VarbitAdapter() {
			super(VARBIT_KEY);
		}
	}

	public static class VarpAdapter extends GamevalAdapter {
		public VarpAdapter() {
			super(VARP_KEY);
		}
	}

	@RequiredArgsConstructor
	public class Handle implements AutoCloseable {
		private final Map<String, Map<String, Integer>> snapshot;

		public Map<String, Integer> getNpcs() {
			return snapshot.get(NPC_KEY);
		}

		public Map<String, Integer> getObjects() {
			return snapshot.get(OBJECT_KEY);
		}

		public Map<String, Integer> getAnims() {
			return snapshot.get(ANIM_KEY);
		}

		public Map<String, Integer> getSpotanims() {
			return snapshot.get(SPOTANIM_KEY);
		}

		public Map<String, Integer> getVarbits() {
			return snapshot.get(VARBIT_KEY);
		}

		public Map<String, Integer> getVarps() {
			return snapshot.get(VARP_KEY);
		}

		public int getNpcId(String name) {
			return getNpcs().get(name);
		}

		public int getObjectId(String name) {
			return getObjects().get(name);
		}

		public int getAnimId(String name) {
			return getAnims().get(name);
		}

		public int getSpotanimId(String name) {
			return getSpotanims().get(name);
		}

		public int getVarbitId(String name) {
			return getVarbits().get(name);
		}

		public int getVarpId(String name) {
			return getVarps().get(name);
		}

		public String getNpcName(int id) {
			return getName(snapshot, NPC_KEY, id);
		}

		public String getObjectName(int id) {
			return getName(snapshot, OBJECT_KEY, id);
		}

		public String getAnimName(int id) {
			return getName(snapshot, ANIM_KEY, id);
		}

		public String getSpotanimName(int id) {
			return getName(snapshot, SPOTANIM_KEY, id);
		}

		public String getVarbitName(int id) {
			return getName(snapshot, VARBIT_KEY, id);
		}

		public String getVarpName(int id) {
			return getName(snapshot, VARP_KEY, id);
		}

		@Override
		public void close() {
			synchronized (LOCK) {
				handles.remove(this);
				queueClearIfUnused();
			}
		}
	}
}
