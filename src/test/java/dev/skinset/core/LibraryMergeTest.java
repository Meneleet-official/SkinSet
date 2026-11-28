package dev.skinset.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class LibraryMergeTest {
	private static SkinPreset look(String id, String name) {
		return new SkinPreset(id, name, "wide");
	}

	private static List<String> ids(List<SkinPreset> list) {
		return list.stream().map(p -> p.id).toList();
	}

	@Test
	void anotherGamesAdditionIsKept() {
		List<SkinPreset> disk = List.of(look("a", "A"), look("b", "B"), look("c", "C"));
		List<SkinPreset> memory = List.of(look("a", "A"), look("b", "B"));
		assertEquals(List.of("a", "b", "c"), ids(LibraryMerge.merge(disk, memory, Set.of(), Set.of())));
	}

	@Test
	void ourDeletionDoesNotComeBack() {
		List<SkinPreset> disk = List.of(look("a", "A"), look("b", "B"));
		List<SkinPreset> memory = List.of(look("a", "A"));
		assertEquals(List.of("a"), ids(LibraryMerge.merge(disk, memory, Set.of("b"), Set.of())));
	}

	@Test
	void ourChangeWinsOtherwiseTheDiskDoes() {
		SkinPreset diskA = look("a", "old A");
		SkinPreset diskB = look("b", "B from disk");
		SkinPreset memA = look("a", "new A");
		SkinPreset memB = look("b", "stale B");
		List<SkinPreset> out = LibraryMerge.merge(List.of(diskA, diskB), List.of(memA, memB), Set.of(), Set.of("a"));
		assertSame(memA, out.get(0));
		assertSame(diskB, out.get(1));
	}

	@Test
	void identicalListsStayTheSame() {
		List<SkinPreset> list = List.of(look("a", "A"), look("b", "B"));
		assertEquals(ids(list), ids(LibraryMerge.merge(list, list, Set.of(), Set.of())));
	}

	@Test
	void diskOrderFirstOurNewLooksAtTheEnd() {
		List<SkinPreset> disk = List.of(look("c", "C"), look("a", "A"));
		List<SkinPreset> memory = List.of(look("a", "A"), look("c", "C"), look("n1", "N1"), look("n2", "N2"));
		assertEquals(List.of("c", "a", "n1", "n2"), ids(LibraryMerge.merge(disk, memory, Set.of(), Set.of("n1", "n2"))));
	}

	@Test
	void aLookTheOtherGameDeletedIsNotBroughtBack() {
		List<SkinPreset> disk = List.of(look("a", "A"));
		List<SkinPreset> memory = List.of(look("a", "A"), look("b", "B")); // b unchanged here, gone from the disk
		assertEquals(List.of("a"), ids(LibraryMerge.merge(disk, memory, Set.of(), Set.of())));
	}
}
