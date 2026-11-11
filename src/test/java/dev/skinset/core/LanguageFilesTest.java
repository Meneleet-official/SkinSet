package dev.skinset.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every language file must be valid JSON with exactly the keys of en_us.json and the same %s / %d holes in each text. */
class LanguageFilesTest {
	private static final Path DIR = Path.of("src/client/resources/assets/skinset/lang");
	private static final Pattern HOLE = Pattern.compile("%(?:\\d+\\$)?[sd]");

	private static JsonObject read(Path file) throws IOException {
		return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
	}

	private static List<Path> files() throws IOException {
		try (Stream<Path> all = Files.list(DIR)) {
			return all.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList();
		}
	}

	private static int holes(String text) {
		return (int) HOLE.matcher(text).results().count();
	}

	@Test
	void everyLanguageHasTheKeysAndHolesOfEnglish() throws IOException {
		JsonObject en = read(DIR.resolve("en_us.json"));
		List<Path> files = files();
		assertTrue(files.size() > 100, "the mod is translated into every language of the game: " + files.size());
		List<String> problems = new ArrayList<>();
		for (Path file : files) {
			JsonObject lang = read(file);
			String name = file.getFileName().toString();
			if (!lang.keySet().equals(en.keySet())) {
				problems.add(name + ": keys differ");
				continue;
			}
			for (String key : en.keySet()) {
				String text = lang.get(key).getAsString();
				if (text.isBlank()) {
					problems.add(name + ": " + key + " is empty");
				} else if (holes(text) != holes(en.get(key).getAsString())) {
					problems.add(name + ": " + key + " has other %s / %d than English");
				}
			}
		}
		assertEquals(List.of(), problems);
	}

	@Test
	void theTwoQuestionsAboutOutsideServicesAreInEveryLanguage() throws IOException {
		// The wording is the consent: a translation must never be left out or turn into an empty string.
		for (Path file : files()) {
			JsonObject lang = read(file);
			for (String key : List.of("skinset.crafty_consent.text", "skinset.capes_consent.text")) {
				assertFalse(lang.get(key).getAsString().length() < 40, file.getFileName() + " " + key);
			}
		}
	}
}
