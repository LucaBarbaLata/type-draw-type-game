package net.czedik.hermann.tdt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import tools.jackson.databind.JsonNode;

import net.czedik.hermann.tdt.actions.AccessAction;
import net.czedik.hermann.tdt.actions.JoinAction;
import net.czedik.hermann.tdt.actions.SettingsAction;
import net.czedik.hermann.tdt.actions.StartAction;
import net.czedik.hermann.tdt.actions.TypeAction;

/** The server ends a round whose time is up, so that a player who lost connection does not block the others. */
class RoundTimerTests {

    private static final byte[] PNG_MAGIC = { (byte) 0x89, 'P', 'N', 'G' };
    private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0 };

    @TempDir
    Path storageDir;

    private GameManager gameManager;
    private String gameId;
    private final List<GameManager> managers = new ArrayList<>();
    private final TestClient alice = new TestClient("alice");
    private final TestClient bob = new TestClient("bob");

    private static class TestClient {
        final Client client;
        final List<JsonNode> messages = new ArrayList<>();

        TestClient(String id) {
            WebSocketSession session = mock(WebSocketSession.class);
            when(session.getId()).thenReturn(id);
            try {
                doAnswer(invocation -> {
                    TextMessage message = invocation.getArgument(0);
                    messages.add(JSONHelper.stringToJsonNode(message.getPayload()));
                    return null;
                }).when(session).sendMessage(any(TextMessage.class));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            client = new Client(session);
        }

        JsonNode last() {
            return messages.get(messages.size() - 1);
        }

        String state() {
            return last().get("state").asString();
        }
    }

    private void startGame(GameMode mode, int roundTimerSeconds) throws IOException {
        gameManager = newGameManager();
        gameId = gameManager.newGame(new CreateGameRequest("alice", "Alice", "A", null));
        gameManager.handleAccessAction(alice.client, new AccessAction(gameId, "alice"));
        gameManager.handleJoinAction(bob.client, new JoinAction(gameId, "bob", "Bob", "B", null));
        SettingsAction settings = new SettingsAction();
        settings.setGameMode(mode);
        gameManager.handleSettingsAction(alice.client, settings);
        gameManager.handleStartAction(alice.client, new StartAction(roundTimerSeconds, 0));
    }

    @AfterEach
    void stopTimers() {
        managers.forEach(m -> executor(m).shutdownNow());
    }

    /** Also what a server restart looks like: a new manager over the same storage, with no timers. */
    private GameManager newGameManager() {
        TdtProperties properties = new TdtProperties();
        properties.setStorageDir(storageDir.toString());
        GameManager manager = new GameManager(properties);
        managers.add(manager);
        return manager;
    }

    private static ScheduledExecutorService executor(GameManager manager) {
        return (ScheduledExecutorService) ReflectionTestUtils.getField(manager, "timerExecutor");
    }

    private void timeout(int round) {
        ReflectionTestUtils.invokeMethod(gameManager, "handleRoundTimeout", gameId, round);
    }

    private void type(TestClient client, String text) {
        gameManager.handleTypeAction(client.client, new TypeAction(text));
    }

    private JsonNode element(int story, int round) {
        return alice.last().get("stories").get(story).get("elements").get(round);
    }

    private byte[] imageFile(JsonNode element) throws IOException {
        String src = element.get("content").asString();
        return Files.readAllBytes(gameManager.getGameDir(gameId).resolve(src.substring(src.lastIndexOf('/') + 1)));
    }

    @Test
    void disconnectedPlayerDoesNotBlockTheGame() throws IOException {
        startGame(GameMode.CLASSIC, 60);
        gameManager.clientDisconnected(bob.client);
        type(alice, "a cat");
        assertEquals("waitForRoundFinish", alice.state());

        timeout(0);
        assertEquals("draw", alice.state());
        assertEquals("(no response)", alice.last().get("text").asString());

        timeout(1);
        assertEquals("stories", alice.state());
        int catStory = element(0, 0).get("content").asString().equals("a cat") ? 0 : 1;
        assertEquals("a cat", element(catStory, 0).get("content").asString());
        assertArrayEquals(PNG_MAGIC, Arrays.copyOf(imageFile(element(catStory, 1)), 4));
    }

    @Test
    void timeoutOfAnAlreadyFinishedRoundIsIgnored() throws IOException {
        startGame(GameMode.CLASSIC, 60);
        type(alice, "a cat");
        type(bob, "a dog");

        timeout(0);

        assertEquals("draw", alice.state());
        assertEquals(2, alice.last().get("round").asInt());
        assertEquals(2, executor(gameManager).shutdownNow().size()); // the outdated one and that of round 1
    }

    @Test
    void withoutATimerNothingIsScheduled() throws IOException {
        startGame(GameMode.CLASSIC, 0);

        assertEquals(0, alice.last().get("roundTimerSeconds").asInt());
        assertTrue(executor(gameManager).shutdownNow().isEmpty());
    }

    @Test
    void abandonedGameWaitsForThePlayersToComeBack() throws IOException {
        startGame(GameMode.CLASSIC, 60);
        gameManager.clientDisconnected(alice.client);
        gameManager.clientDisconnected(bob.client);

        timeout(0);

        TestClient back = new TestClient("alice2");
        gameManager.handleAccessAction(back.client, new AccessAction(gameId, "alice"));
        assertEquals("type", back.state());
        assertEquals(1, back.last().get("round").asInt());
        assertEquals(60, back.last().get("roundTimerSeconds").asInt());
        assertEquals(2, executor(gameManager).shutdownNow().size()); // the one fired by hand above and the new one
    }

    @Test
    void reloadingThePageDoesNotGiveMoreTime() throws Exception {
        startGame(GameMode.CLASSIC, 60);
        Thread.sleep(1100);

        TestClient reloaded = new TestClient("alice2");
        gameManager.handleAccessAction(reloaded.client, new AccessAction(gameId, "alice"));

        int remaining = reloaded.last().get("roundTimerSeconds").asInt();
        assertTrue(remaining < 60 && remaining > 0, "remaining: " + remaining);
        assertEquals(1, executor(gameManager).shutdownNow().size());
    }

    @Test
    void timerIsStartedAgainAfterAServerRestart() throws IOException {
        startGame(GameMode.CLASSIC, 60);
        GameManager restarted = newGameManager();

        TestClient back = new TestClient("alice2");
        restarted.handleAccessAction(back.client, new AccessAction(gameId, "alice"));

        assertEquals(60, back.last().get("roundTimerSeconds").asInt());
        assertEquals(1, executor(restarted).shutdownNow().size());
    }

    @Test
    void missingPhotoIsReplacedAndALateOneIsNotTakenForADrawing() throws IOException {
        startGame(GameMode.PICTURE_PERFECT, 60);
        gameManager.handleReceiveDrawing(alice.client, ByteBuffer.wrap(JPEG));

        timeout(0);
        assertEquals("draw", bob.state());

        gameManager.handleReceiveDrawing(bob.client, ByteBuffer.wrap(JPEG));
        assertEquals("draw", bob.state());

        timeout(1);
        assertEquals("stories", bob.state());
        assertEquals("photo", element(0, 0).get("type").asString());
        assertEquals("photo", element(1, 0).get("type").asString());
    }

    @Test
    void storingTheStateLeavesNoTemporaryFile() throws IOException {
        startGame(GameMode.CLASSIC, 60);
        type(alice, "a cat");
        type(bob, "a dog");

        Path gameDir = gameManager.getGameDir(gameId);
        assertEquals(1, JSONHelper.stringToJsonNode(Files.readString(gameDir.resolve(Game.STATE_FILENAME))).get("round").asInt());
        assertFalse(Files.exists(gameDir.resolve(Game.STATE_FILENAME + ".tmp")));
    }
}
