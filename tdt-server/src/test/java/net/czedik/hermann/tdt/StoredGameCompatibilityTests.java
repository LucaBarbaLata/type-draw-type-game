package net.czedik.hermann.tdt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.czedik.hermann.tdt.playerstate.FrontendStory;

/** Games stored by earlier versions must stay readable: the gallery shows them for as long as the files exist. */
class StoredGameCompatibilityTests {

    private static final String GAME_ID = "abcde";

    @TempDir
    Path storageDir;

    private FrontendStory[] storiesOf(String stateJson) throws IOException {
        TdtProperties properties = new TdtProperties();
        properties.setStorageDir(storageDir.toString());
        GameManager gameManager = new GameManager(properties);
        Path gameDir = gameManager.getGameDir(GAME_ID);
        Files.createDirectories(gameDir);
        Files.writeString(gameDir.resolve(Game.STATE_FILENAME), stateJson);
        return gameManager.getFinishedGameStories(GAME_ID);
    }

    @Test
    void stateFileWithOnlyTheOriginalFieldsIsLoaded() throws IOException {
        FrontendStory[] stories = storiesOf("""
                {"players":[{"id":"a","name":"Alice","face":"A","isCreator":true},{"id":"b","name":"Bob","face":"B"}],
                 "round":2,"state":"Finished","gameMatrix":[[0,1],[1,0]],
                 "stories":[{"elements":[{"type":"text","content":"a cat"},{"type":"image","content":"x.png"}]},
                            {"elements":[{"type":"text","content":"a dog"},{"type":"image","content":"y.png"}]}]}
                """);

        assertNotNull(stories);
        assertEquals("a cat", stories[0].elements()[0].content());
        assertEquals("Bob", stories[0].elements()[1].player().name());
    }

    @Test
    void damagedStateFileIsTreatedAsAnUnknownGame() throws IOException {
        assertNull(storiesOf("{\"players\":[{\"id\":\"a\""));
    }
}
