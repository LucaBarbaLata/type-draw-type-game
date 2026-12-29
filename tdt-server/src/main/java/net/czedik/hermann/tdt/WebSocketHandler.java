package net.czedik.hermann.tdt;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import net.czedik.hermann.tdt.actions.AccessAction;
import net.czedik.hermann.tdt.actions.BanAction;
import net.czedik.hermann.tdt.actions.ChatAction;
import net.czedik.hermann.tdt.actions.KickAction;
import net.czedik.hermann.tdt.actions.DrawingReplayAction;
import net.czedik.hermann.tdt.actions.TeamStrokeAction;
import net.czedik.hermann.tdt.actions.TeamCanvasRequestAction;
import net.czedik.hermann.tdt.actions.TeamCanvasSyncAction;
import net.czedik.hermann.tdt.actions.TeamReadyAction;
import net.czedik.hermann.tdt.actions.JoinAction;
import net.czedik.hermann.tdt.actions.SettingsAction;
import net.czedik.hermann.tdt.actions.StartAction;
import net.czedik.hermann.tdt.actions.TypeAction;
import net.czedik.hermann.tdt.actions.RateDrawingAction;
import net.czedik.hermann.tdt.actions.SpectatorSnapshotAction;
import net.czedik.hermann.tdt.actions.VoteAction;

public class WebSocketHandler extends AbstractWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(WebSocketHandler.class);

    private final Map<WebSocketSession, Client> clients = new ConcurrentHashMap<>();

    private final GameManager gameManager;

    private final ScheduledExecutorService executorService = Executors.newSingleThreadScheduledExecutor();

    public WebSocketHandler(GameManager gameManager, long keepClientsAliveIntervalSeconds) {
        this.gameManager = gameManager;

        executorService.scheduleWithFixedDelay(this::keepClientsActive,
                keepClientsAliveIntervalSeconds, keepClientsAliveIntervalSeconds, TimeUnit.SECONDS);
    }

    /**
     * This is necessary, because when proxying via nginx, nginx will automatically
     * close the Websocket connection if there is no activity for 30 seconds.
     */
    private void keepClientsActive() {
        for (Client client : clients.values()) {
            client.ping();
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        clients.put(session, new Client(session));
        log.info("Connection {} from: {} (total clients: {})", session.getId(), getHostname(session), clients.size());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Client client = clients.remove(session);
        log.info("Closed connection {} ({}) with status {} (total clients: {})", session.getId(), getHostname(session),
                status, clients.size());
        gameManager.clientDisconnected(client);
    }

    @Override
    public void handleTextMessage(WebSocketSession session, TextMessage message) throws JsonProcessingException {
        Client client = Objects.requireNonNull(clients.get(session));
        String payload = message.getPayload();
        JsonNode actionMessage = JSONHelper.stringToJsonNode(payload);
        String action = actionMessage.get("action").asText();
        // never log the content: messages can embed whole images (replays, spectator snapshots, team canvas)
        if ("teamStroke".equals(action) || "spectatorSnapshot".equals(action)) {
            // sent continuously while somebody is drawing
            log.debug("Client {} sent action {} ({} chars)", client.getId(), action, payload.length());
        } else {
            log.info("Client {} sent action {} ({} chars)", client.getId(), action, payload.length());
        }
        JsonNode content = actionMessage.get("content");
        if ("access".equals(action)) {
            AccessAction accessAction = JSONHelper.objectMapper.treeToValue(content, AccessAction.class);
            gameManager.handleAccessAction(client, accessAction);
        } else if ("join".equals(action)) {
            JoinAction joinAction = JSONHelper.objectMapper.treeToValue(content, JoinAction.class);
            gameManager.handleJoinAction(client, joinAction);
        } else if ("settings".equals(action)) {
            SettingsAction settingsAction = JSONHelper.objectMapper.treeToValue(content, SettingsAction.class);
            gameManager.handleSettingsAction(client, settingsAction);
        } else if ("start".equals(action)) {
            StartAction startAction = content != null
                    ? JSONHelper.objectMapper.treeToValue(content, StartAction.class)
                    : new StartAction(0, 0);
            gameManager.handleStartAction(client, startAction);
        } else if ("vote".equals(action)) {
            VoteAction voteAction = JSONHelper.objectMapper.treeToValue(content, VoteAction.class);
            gameManager.handleVoteAction(client, voteAction);
        } else if ("rateDrawing".equals(action)) {
            RateDrawingAction rateDrawingAction = JSONHelper.objectMapper.treeToValue(content, RateDrawingAction.class);
            gameManager.handleRateDrawingAction(client, rateDrawingAction);
        } else if ("type".equals(action)) {
            TypeAction typeAction = JSONHelper.objectMapper.treeToValue(content, TypeAction.class);
            gameManager.handleTypeAction(client, typeAction);
        } else if ("drawingReplay".equals(action)) {
            DrawingReplayAction replayAction = JSONHelper.objectMapper.treeToValue(content, DrawingReplayAction.class);
            gameManager.handleDrawingReplayAction(client, replayAction);
        } else if ("chat".equals(action)) {
            ChatAction chatAction = JSONHelper.objectMapper.treeToValue(content, ChatAction.class);
            gameManager.handleChatAction(client, chatAction);
        } else if ("roundChat".equals(action)) {
            ChatAction chatAction = JSONHelper.objectMapper.treeToValue(content, ChatAction.class);
            gameManager.handleRoundChatAction(client, chatAction);
        } else if ("kick".equals(action)) {
            KickAction kickAction = JSONHelper.objectMapper.treeToValue(content, KickAction.class);
            gameManager.handleKickAction(client, kickAction);
        } else if ("ban".equals(action)) {
            BanAction banAction = JSONHelper.objectMapper.treeToValue(content, BanAction.class);
            gameManager.handleBanAction(client, banAction);
        } else if ("teamStroke".equals(action)) {
            TeamStrokeAction teamStrokeAction = JSONHelper.objectMapper.treeToValue(content, TeamStrokeAction.class);
            gameManager.handleTeamStrokeAction(client, teamStrokeAction);
        } else if ("teamCanvasRequest".equals(action)) {
            TeamCanvasRequestAction teamCanvasRequestAction = JSONHelper.objectMapper.treeToValue(content, TeamCanvasRequestAction.class);
            gameManager.handleTeamCanvasRequestAction(client, teamCanvasRequestAction);
        } else if ("teamCanvasSync".equals(action)) {
            TeamCanvasSyncAction teamCanvasSyncAction = JSONHelper.objectMapper.treeToValue(content, TeamCanvasSyncAction.class);
            gameManager.handleTeamCanvasSyncAction(client, teamCanvasSyncAction);
        } else if ("teamReady".equals(action)) {
            TeamReadyAction teamReadyAction = JSONHelper.objectMapper.treeToValue(content, TeamReadyAction.class);
            gameManager.handleTeamReadyAction(client, teamReadyAction);
        } else if ("rematch".equals(action)) {
            gameManager.handleRematchAction(client);
        } else if ("spectatorSnapshot".equals(action)) {
            SpectatorSnapshotAction snapshotAction = JSONHelper.objectMapper.treeToValue(content, SpectatorSnapshotAction.class);
            gameManager.handleSpectatorSnapshotAction(client, snapshotAction);
        } else {
            throw new IllegalArgumentException("Unknown action: " + action);
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        Client client = Objects.requireNonNull(clients.get(session));
        log.info("Received image (size: {}KB) from client {}", message.getPayloadLength() / 1000, client.getId());

        gameManager.handleReceiveDrawing(client, message.getPayload());
    }

    private static String getHostname(WebSocketSession session) {
        InetSocketAddress remoteAddress = session.getRemoteAddress();
        return remoteAddress != null ? remoteAddress.getHostName() : null;
    }
}
