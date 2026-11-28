package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SessionProfileTest {
	@Test
	void readsTheSignedTexturesProperty() {
		String json = "{\"id\":\"0123\",\"name\":\"Steve\",\"properties\":[{\"name\":\"other\",\"value\":\"x\"},"
				+ "{\"name\":\"textures\",\"value\":\"VALUE\",\"signature\":\"SIG\"}]}";
		SessionProfile profile = SessionProfile.parse(json);
		assertEquals(new SessionProfile("VALUE", "SIG"), profile);
	}

	@Test
	void anythingElseIsNoAnswer() {
		assertNull(SessionProfile.parse("{\"properties\":[]}"));
		assertNull(SessionProfile.parse("{\"properties\":[{\"name\":\"textures\",\"value\":\"v\"}]}")); // unsigned: not used
		assertNull(SessionProfile.parse("[1,2]"));
		assertNull(SessionProfile.parse("not json"));
		assertNull(SessionProfile.parse("{\"error\":\"TooManyRequestsException\"}"));
	}
}
