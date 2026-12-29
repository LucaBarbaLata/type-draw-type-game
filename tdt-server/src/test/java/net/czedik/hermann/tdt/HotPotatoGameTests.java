package net.czedik.hermann.tdt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.fasterxml.jackson.databind.JsonNode;

import net.czedik.hermann.tdt.actions.AccessAction;
import net.czedik.hermann.tdt.actions.JoinAction;
import net.czedik.hermann.tdt.actions.KickAction;
import net.czedik.hermann.tdt.actions.SettingsAction;
import net.czedik.hermann.tdt.actions.StartAction;

/** Hot Potato games driven through the {@link GameManager}, which owns the timer that rotates the canvases. */
class HotPotatoGameTests {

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
    }

    @BeforeEach
    void createLobby() throws IOException {
        gameManager = newGameManager();
        gameId = gameManager.newGame(new CreateGameRequest("alice", "Alice", "A", null));
        gameManager.handleAccessAction(alice.client, new AccessAction(gameId, "alice"));
        gameManager.handleJoinAction(bob.client, new JoinAction(gameId, "bob", "Bob", "B", null));
        SettingsAction settings = new SettingsAction();
        settings.setPublic(true);
        settings.setGameMode(GameMode.HOT_POTATO);
        settings.setHotPotatoIntervalSeconds(10);
        settings.setHotPotatoTotalSeconds(30);
        gameManager.handleSettingsAction(alice.client, settings);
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
        return (ScheduledExecutorService) ReflectionTestUtils.getField(manager, "hotPotatoExecutor");
    }

    private void start(TestClient client) {
        gameManager.handleStartAction(client.client, new StartAction(0, 0));
    }

    private void tick() {
        ReflectionTestUtils.invokeMethod(gameManager, "handleHotPotatoTick", gameId);
    }

    @Test
    void spectatorCanWatchAndTheGameGoesOnToTheEnd() {
        start(alice);
        TestClient spectator = new TestClient("spectator");
        gameManager.handleAccessAction(spectator.client, new AccessAction(gameId, "somebody"));

        assertEquals("spectator", spectator.last().get("state").asText());
        assertEquals(1, spectator.last().get("round").asInt());
        assertEquals(3, spectator.last().get("rounds").asInt());
        assertEquals(2, spectator.last().get("waitingForPlayers").size());

        gameManager.handleReceiveDrawing(alice.client, ByteBuffer.wrap(new byte[] { 1 }));

        assertEquals(1, spectator.last().get("waitingForPlayers").size());
        assertEquals("Bob", spectator.last().get("waitingForPlayers").get(0).get("name").asText());
        JsonNode drawing = spectator.last().get("stories").get(0).get("elements").get(0);
        assertEquals("Alice", drawing.get("player").get("name").asText());

        tick();
        assertEquals(2, spectator.last().get("round").asInt());
        assertEquals(2, alice.last().get("rotationNumber").asInt());

        tick();
        tick();
        assertEquals("stories", spectator.last().get("state").asText());
        assertEquals("stories", alice.last().get("state").asText());
    }

    @Test
    void startingTwiceSchedulesOnlyOneTick() {
        start(alice);
        start(alice);
        start(bob);

        assertEquals(1, executor(gameManager).shutdownNow().size());
    }

    @Test
    void reconnectingSchedulesNoSecondTick() {
        start(alice);
        gameManager.handleAccessAction(new TestClient("alice-tab2").client, new AccessAction(gameId, "alice"));

        assertEquals(1, executor(gameManager).shutdownNow().size());
    }

    @Test
    void timerIsStartedAgainAfterAServerRestart() {
        start(alice);
        GameManager restarted = newGameManager();

        restarted.handleAccessAction(new TestClient("alice2").client, new AccessAction(gameId, "alice"));
        restarted.handleAccessAction(new TestClient("bob2").client, new AccessAction(gameId, "bob"));

        assertEquals(1, executor(restarted).shutdownNow().size());
    }

    @Test
    void kickUpdatesThePlayerCountInThePublicList() {
        assertEquals(2, gameManager.getPublicGames().get(0).playerCount());

        gameManager.handleKickAction(alice.client, new KickAction("Bob"));

        assertEquals(1, gameManager.getPublicGames().get(0).playerCount());
    }
}
