package net.czedik.hermann.tdt;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.commons.lang3.RandomStringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.function.Consumer;
import net.czedik.hermann.tdt.GameLoader.GameRef;
import net.czedik.hermann.tdt.actions.AccessAction;
import net.czedik.hermann.tdt.actions.BanAction;
import net.czedik.hermann.tdt.actions.ChatAction;
import net.czedik.hermann.tdt.actions.KickAction;
import net.czedik.hermann.tdt.actions.JoinAction;
import net.czedik.hermann.tdt.actions.SettingsAction;
import net.czedik.hermann.tdt.actions.StartAction;
import net.czedik.hermann.tdt.actions.DrawingReplayAction;
import net.czedik.hermann.tdt.actions.SpectatorSnapshotAction;
import net.czedik.hermann.tdt.actions.TeamStrokeAction;
import net.czedik.hermann.tdt.actions.TeamCanvasRequestAction;
import net.czedik.hermann.tdt.actions.TeamCanvasSyncAction;
import net.czedik.hermann.tdt.actions.TeamReadyAction;
import net.czedik.hermann.tdt.actions.TypeAction;
import net.czedik.hermann.tdt.actions.RateDrawingAction;
import net.czedik.hermann.tdt.actions.VoteAction;
import net.czedik.hermann.tdt.playerstate.UnknownGameState;

@Service
public class GameManager {
    private static final Logger log = LoggerFactory.getLogger(GameManager.class);

    private static final String CHARACTERS_WITHOUT_AMBIGUOUS = "23456789abcdefghijkmnpqrstuvwxyz";
    private static final int GAME_ID_LENGTH = 5;

    /** How long after the end of a round the submissions of connected clients may still arrive. */
    private static final int ROUND_GRACE_SECONDS = 10;

    private static final Pattern gameIdPattern = Pattern
            .compile("[" + CHARACTERS_WITHOUT_AMBIGUOUS + "]{" + GAME_ID_LENGTH + "}");

    private final ScheduledExecutorService timerExecutor = Executors.newSingleThreadScheduledExecutor();

    // guarded by this
    private final Map<String, GameLoader> gameLoaders = new HashMap<>();

    // guarded by this
    private final Map<Client, GameRef> clientToGameRef = new HashMap<>();

    // guarded by this
    private final Map<String, PublicGameInfo> publicGamesRegistry = new HashMap<>();

    // IDs of the Hot Potato games that have a tick scheduled. guarded by this
    private final Set<String> hotPotatoTimers = new HashSet<>();

    // Game ID -> the round for which a timeout is scheduled. guarded by this
    private final Map<String, Integer> roundTimers = new HashMap<>();

    private final Path gamesPath;

    private final TdtProperties.Limits limits;

    private final boolean publicGamesEnabled;

    public GameManager(TdtProperties properties) {
        Path storageDirPath = Path.of(properties.getStorageDir()).toAbsolutePath().normalize();
        log.info("Using storage path: {}", storageDirPath);
        gamesPath = storageDirPath.resolve("games");
        limits = properties.getLimits();
        publicGamesEnabled = properties.getPublicGames().isEnabled();
        log.info("Limits: maxPlayers={}, maxChatMessages={}, maxChatTextLength={}, maxUploadBytes={}; publicGamesEnabled={}",
                limits.getMaxPlayers(), limits.getMaxChatMessages(), limits.getMaxChatTextLength(),
                limits.getMaxUploadBytes(), publicGamesEnabled);
    }

    public String newGame(CreateGameRequest createGameRequest) throws IOException {
        String gameId = generateAndReserveNewGameId();
        Path gameDir = getGameDir(gameId);
        Player player = new Player(createGameRequest.playerId(), createGameRequest.playerName(),
                createGameRequest.playerFace(), true, createGameRequest.playerDevice());
        Game newGame = new Game(gameId, gameDir, player, limits, publicGamesEnabled);

        GameRef gameRef = getGameRef(gameId);
        try {
            gameRef.setNewGame(newGame);
        } finally {
            closeGameRef(gameRef);
        }

        return newGame.gameId;
    }

    public void handleAccessAction(Client client, AccessAction accessAction) {
        handleAccessOrJoinAction(client, game -> game.access(client, accessAction), accessAction.gameId());
    }

    public void handleJoinAction(Client client, JoinAction joinAction) {
        handleAccessOrJoinAction(client, game -> {
            boolean result = game.join(client, joinAction);
            updatePublicRegistry(game);
            return result;
        }, joinAction.gameId());
    }

    private void handleAccessOrJoinAction(Client client, Function<Game, Boolean> actionHandler, String gameId) {
        try {
            validateGameId(gameId);
        } catch (IllegalArgumentException e) {
            handleGameUnknown(client);
            return;
        }

        GameRef gameRef = getGameRef(gameId);
        boolean added = false;
        try {
            added = gameRef.useGame(game -> {
                if (game == null) {
                    handleGameUnknown(client);
                    return false;
                }
                // Timers do not survive a server restart, so the first one back in the game starts it again
                ensureHotPotatoTimer(game);
                ensureRoundTimer(game);
                return actionHandler.apply(game);
            });
        } finally {
            if (added) {
                associateClientWithGameRef(client, gameRef);
            } else {
                closeGameRef(gameRef);
            }
        }
    }

    private void associateClientWithGameRef(Client client, GameRef gameRef) {
        GameRef previousGameRefForClient;
        synchronized (this) {
            previousGameRefForClient = clientToGameRef.put(client, gameRef);
        }
        if (previousGameRefForClient != null) {
            log.warn("Client {} unexpectedly switched between games. New game: {} - Old game: {}",
                    client.getId(), gameRef.getGameId(), previousGameRefForClient.getGameId());
            closeGameRef(previousGameRefForClient);
        }
    }

    private GameRef getGameRef(String gameId) {
        GameRef gameRef;
        synchronized (this) {
            GameLoader gameLoader = gameLoaders.computeIfAbsent(gameId,
                    id -> new GameLoader(gameId, getGameDir(gameId), limits, publicGamesEnabled));
            log.info("Access to game loader of game {} (total number of game loaders: {})", gameId, gameLoaders.size());
            gameRef = gameLoader.getGameRef();
        }
        return gameRef;
    }

    private void closeGameRef(GameRef gameRef) {
        gameRef.close();
        removeGameLoaderIfUnused(gameRef.getGameId());
    }

    private void removeGameLoaderIfUnused(String gameId) {
        synchronized (this) {
            GameLoader gameLoader = gameLoaders.get(gameId);
            if (gameLoader != null) {
                if (gameLoader.isUnused()) {
                    gameLoaders.remove(gameId);
                    log.info("Removed unused game loader for game {} (total number of loaders: {})", gameLoader.gameId,
                            gameLoaders.size());
                }
            }
        }
    }

    private void handleGameUnknown(Client client) {
        client.send(new UnknownGameState());
    }

    // synchronized is important here to avoid a potential double generation of the same id
    private synchronized String generateAndReserveNewGameId() throws IOException {
        String gameId;
        Path gameDir;
        boolean retry = false;
        do {
            gameId = RandomStringUtils.random(GAME_ID_LENGTH, CHARACTERS_WITHOUT_AMBIGUOUS);
            gameDir = getGameDir(gameId);
            retry = Files.exists(gameDir);
            if (retry) {
                log.info("Retrying generation of new gameId, because generated id '{}' already exists.", gameId);
            }
        } while (retry);
        Files.createDirectories(gameDir);
        return gameId;
    }

    public Path getGameDir(String gameId) {
        validateGameId(gameId);
        // split gameId into two parts. this makes sure we do not create too many
        // folders on one level
        Path gameDir = gamesPath.resolve(gameId.substring(0, 2)).resolve(gameId.substring(2, GAME_ID_LENGTH))
                .normalize();
        // defense in depth against path traversal (issue #56): the id pattern already excludes
        // separators and dots, but every file access of a game is resolved against this directory
        if (!gameDir.startsWith(gamesPath) || gameDir.equals(gamesPath)) {
            throw new IllegalArgumentException("Invalid gameId: " + gameId);
        }
        return gameDir;
    }

    public static void validateGameId(String gameId) {
        if (gameId.length() != GAME_ID_LENGTH)
            throw new IllegalArgumentException("Wrong gameId length");
        if (!gameIdPattern.matcher(gameId).matches()) {
            throw new IllegalArgumentException("Invalid gameId: " + gameId);
        }
    }

    private void updatePublicRegistry(Game game) {
        if (game == null || !publicGamesEnabled) return;
        PublicGameInfo info = game.getPublicInfo();
        synchronized (this) {
            if (info == null) {
                publicGamesRegistry.remove(game.gameId);
            } else {
                publicGamesRegistry.put(game.gameId, info);
            }
        }
    }

    public List<PublicGameInfo> getPublicGames() {
        synchronized (this) {
            return new ArrayList<>(publicGamesRegistry.values());
        }
    }

    public net.czedik.hermann.tdt.playerstate.FrontendStory[] getFinishedGameStories(String gameId) {
        try {
            validateGameId(gameId);
        } catch (IllegalArgumentException e) {
            return null;
        }
        GameRef gameRef = getGameRef(gameId);
        try {
            return gameRef.useGame(game -> {
                if (game == null) return null;
                return game.getFinishedStoriesForGallery();
            });
        } finally {
            closeGameRef(gameRef);
        }
    }

    public void clientDisconnected(Client client) {
        GameRef gameRef;
        synchronized (this) {
            gameRef = clientToGameRef.remove(client);
        }
        if (gameRef == null) {
            return;
        }
        try {
            gameRef.useGame(game -> {
                if (game != null) {
                    game.clientDisconnected(client);
                    updatePublicRegistry(game);
                }
            });
        } finally {
            closeGameRef(gameRef);
        }
    }

    private GameRef getGameRefForClient(Client client) {
        synchronized (this) {
            return clientToGameRef.get(client);
        }
    }

    public void handleSettingsAction(Client client, SettingsAction settingsAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle settings. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.settings(client, settingsAction);
            updatePublicRegistry(game);
        });
    }

    public void handleStartAction(Client client, StartAction startAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle start. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.start(client, startAction);
            ensureHotPotatoTimer(game);
            ensureRoundTimer(game);
            updatePublicRegistry(game);
        });
    }

    /**
     * Schedules the next tick of a running Hot Potato game, unless one is scheduled already: a game must never have
     * two timers, or its rotations advance too early. Only call this while holding the game (inside useGame).
     */
    private void ensureHotPotatoTimer(Game game) {
        if (!game.isHotPotatoActive()) return;
        synchronized (this) {
            if (!hotPotatoTimers.add(game.gameId)) return;
        }
        scheduleHotPotatoTick(game.gameId, game.getHotPotatoTickDelay());
    }

    private void scheduleHotPotatoTick(String gameId, int delaySeconds) {
        log.info("GameManager: scheduling hot potato tick for game {} in {}s", gameId, delaySeconds);
        timerExecutor.schedule(() -> handleHotPotatoTick(gameId), delaySeconds, TimeUnit.SECONDS);
    }

    private void handleHotPotatoTick(String gameId) {
        log.info("GameManager: hot potato tick firing for game {}", gameId);
        GameRef gameRef = getGameRef(gameId);
        try {
            gameRef.useGame(game -> {
                synchronized (this) {
                    hotPotatoTimers.remove(gameId);
                }
                if (game == null) return;
                try {
                    game.hotPotatoTick();
                } finally {
                    // even if this tick failed, the game must not be left without a timer
                    ensureHotPotatoTimer(game);
                }
            });
        } catch (RuntimeException e) {
            // the executor would swallow it silently
            log.error("Hot potato tick failed for game {}", gameId, e);
        } finally {
            closeGameRef(gameRef);
        }
    }

    /**
     * Makes sure that a timeout is scheduled for the current round of a game with a round timer. To be called
     * whenever the round may have changed, while holding the game (inside useGame).
     */
    private void ensureRoundTimer(Game game) {
        int round = game.getRound();
        synchronized (this) {
            if (!game.hasRoundTimer()) {
                roundTimers.remove(game.gameId);
                return;
            }
            Integer scheduledRound = roundTimers.put(game.gameId, round);
            if (scheduledRound != null && scheduledRound == round) return;
            if (scheduledRound == null) {
                // The round just started, or its timer is gone (server restart, or everybody had left):
                // whoever is back gets the full time
                game.restartRoundClock();
            }
        }
        long delaySeconds = (long) game.getRoundTimerSeconds() + ROUND_GRACE_SECONDS;
        log.info("GameManager: scheduling timeout of round {} for game {} in {}s", round, game.gameId, delaySeconds);
        timerExecutor.schedule(() -> handleRoundTimeout(game.gameId, round), delaySeconds, TimeUnit.SECONDS);
    }

    private void handleRoundTimeout(String gameId, int round) {
        if (!isRoundTimerCurrent(gameId, round)) return; // the round was finished in time

        GameRef gameRef = getGameRef(gameId);
        try {
            gameRef.useGame(game -> {
                // check again, now that nobody else can change the game
                if (!isRoundTimerCurrent(gameId, round)) return;
                synchronized (this) {
                    roundTimers.remove(gameId);
                }
                if (game == null) return;
                try {
                    if (game.finishRoundAfterTimeout()) {
                        ensureRoundTimer(game);
                    }
                    // otherwise nobody is connected: the timer starts again when somebody is back
                } catch (IOException e) {
                    log.error("Error finishing round {} of game {} after its timeout", round, gameId, e);
                    ensureRoundTimer(game); // try again later
                }
            });
        } catch (RuntimeException e) {
            // the executor would swallow it silently
            log.error("Round timeout failed for game {}", gameId, e);
        } finally {
            closeGameRef(gameRef);
        }
    }

    private synchronized boolean isRoundTimerCurrent(String gameId, int round) {
        Integer scheduledRound = roundTimers.get(gameId);
        return scheduledRound != null && scheduledRound == round;
    }

    public void handleVoteAction(Client client, VoteAction voteAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle vote. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.vote(client, voteAction);
        });
    }

    public void handleRateDrawingAction(Client client, RateDrawingAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle rateDrawing. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.rateDrawing(client, action);
        });
    }

    public void handleTypeAction(Client client, TypeAction typeAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle type. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.type(client, typeAction);
            ensureRoundTimer(game);
        });
    }

    public void handleDrawingReplayAction(Client client, DrawingReplayAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle drawing replay. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            try {
                game.drawingReplay(client, action);
            } catch (IOException e) {
                log.error("Error handling drawing replay for client {}", client.getId(), e);
            }
        });
    }

    public void handleChatAction(Client client, ChatAction chatAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle chat. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.chat(client, chatAction);
        });
    }

    public void handleRoundChatAction(Client client, ChatAction chatAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle roundChat. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.roundChat(client, chatAction);
        });
    }

    public void handleKickAction(Client client, KickAction kickAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle kick. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.kick(client, kickAction);
            updatePublicRegistry(game);
        });
    }

    public void handleBanAction(Client client, BanAction banAction) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle ban. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.ban(client, banAction);
            updatePublicRegistry(game);
        });
    }

    public void handleTeamStrokeAction(Client client, TeamStrokeAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle teamStroke. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.teamStroke(client, action);
        });
    }

    public void handleTeamCanvasRequestAction(Client client, TeamCanvasRequestAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle teamCanvasRequest. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.teamCanvasRequest(client, action);
        });
    }

    public void handleTeamCanvasSyncAction(Client client, TeamCanvasSyncAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle teamCanvasSync. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.teamCanvasSync(client, action);
        });
    }

    public void handleTeamReadyAction(Client client, TeamReadyAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle teamReady. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            game.teamReady(client, action);
        });
    }

    public void handleRematchAction(Client client) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle rematch. Client {} unknown", client.getId());
            return;
        }

        // Step 1: get rematch data from the finished game
        Function<Game, Game.RematchData> rematchFn = game -> game.prepareRematch(client);
        Game.RematchData rematchData = gameRef.useGame(rematchFn);
        if (rematchData == null) return;

        // Step 2: create a new game with the same creator and settings
        String newGameId;
        try {
            newGameId = generateAndReserveNewGameId();
        } catch (IOException e) {
            log.error("Failed to generate new game ID for rematch", e);
            gameRef.useGame(Game::rematchFailed);
            return;
        }
        Path newGameDir = getGameDir(newGameId);
        Player creator = new Player(rematchData.creatorId(), rematchData.creatorName(), rematchData.creatorFace(),
                true, rematchData.creatorDevice());
        Game newGame = new Game(newGameId, newGameDir, creator, limits, publicGamesEnabled);
        newGame.applyRematchSettings(rematchData);

        GameRef newGameRef = getGameRef(newGameId);
        try {
            newGameRef.setNewGame(newGame);
        } finally {
            closeGameRef(newGameRef);
        }

        log.info("Rematch created: {} -> {}", gameRef.getGameId(), newGameId);

        // Step 3: broadcast the new game ID to all connected clients of the old game
        gameRef.useGame((Consumer<Game>) game -> game.broadcastRematch(newGameId));
    }

    public void handleSpectatorSnapshotAction(Client client, SpectatorSnapshotAction action) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            return; // silently ignore — no log spam since this can happen normally
        }
        gameRef.useGame(game -> {
            game.spectatorSnapshot(client, action);
        });
    }

    public void handleReceiveDrawing(Client client, ByteBuffer image) {
        GameRef gameRef = getGameRefForClient(client);
        if (gameRef == null) {
            log.warn("Cannot handle receive drawing. Client {} unknown", client.getId());
            return;
        }
        gameRef.useGame(game -> {
            try {
                game.draw(client, image);
                ensureRoundTimer(game);
            } catch (IOException e) {
                log.error("Error handling draw action for client {}", client.getId(), e);
            }
        });
    }
}
