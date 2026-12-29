import React from "react";
import ReactDOM from "react-dom";
import { useParams, useNavigate } from "react-router-dom";
import styled, { css, keyframes } from "styled-components";

const fadeUp = keyframes`
  from { opacity: 0; transform: translateY(2vmin); }
  to   { opacity: 1; transform: translateY(0); }
`;

const muteIn = keyframes`
  from { opacity: 0; transform: scale(0.4) translateY(3vmin); }
  to   { opacity: 1; transform: scale(1) translateY(0); }
`;

const connPulse = keyframes`
  0%, 100% { opacity: 1; }
  50%       { opacity: 0.25; }
`;

const scanPulse = keyframes`
  0%, 100% { opacity: 0.35; letter-spacing: 0.32em; }
  50%       { opacity: 1;    letter-spacing: 0.42em; }
`;

import { GameMode, PlayerInfo, StoryContent, StrokeSegment, RemoteStroke } from "./model";
import { getPlayerId, getDeviceType } from "./helpers";
import Type from "./Type";
import Upload from "./Upload";
import Draw from "./Draw";
import BigLogoScreen from "./BigLogoScreen";
import {
  WaitForPlayersScreen,
  WaitForGameStartScreen,
  GameSettings,
} from "./BeforeGameStartScreens";
import GameFinishedAnimation from "./GameFinishedAnimation";
import Stories from "./Stories";
import SpectatorView from "./SpectatorView";
import { Join } from "./CreateOrJoin";
import { ConnectionLostErrorDialog } from "./ErrorDialogs";
import { useAudio } from "./audio/useAudio";
import { type ChatMessage } from "./Chat";
import ThemedIcon from "./ThemedIcon";
import ToastStack from "./Toasts";
import { clearToasts, pushToast } from "./toastStore";

interface PlayerState {
  state: string;
}

interface WaitForPlayersState extends PlayerState {
  state: "waitForPlayers";
  players: PlayerInfo[];
  chatEnabled: boolean;
  chatMessages: ChatMessage[];
  gameMode: GameMode;
  hotPotatoIntervalSeconds: number;
  hotPotatoTotalSeconds: number;
}

function isWaitForPlayersState(
  playerState: PlayerState
): playerState is WaitForPlayersState {
  return playerState.state === "waitForPlayers";
}

interface WaitForGameStartState extends PlayerState {
  state: "waitForGameStart";
  players: PlayerInfo[];
  chatEnabled: boolean;
  chatMessages: ChatMessage[];
  gameMode: GameMode;
  hotPotatoIntervalSeconds: number;
  hotPotatoTotalSeconds: number;
}

function isWaitForGameStartState(
  playerState: PlayerState
): playerState is WaitForGameStartState {
  return playerState.state === "waitForGameStart";
}

interface TypeState extends PlayerState {
  state: "type";
  round: number;
  rounds: number;
  drawingSrc: string | null;
  artist: PlayerInfo | null;
  roundTimerSeconds: number;
  gameMode: GameMode;
  teamPartner?: PlayerInfo;
}

function isTypeState(playerState: PlayerState): playerState is TypeState {
  return playerState.state === "type";
}

interface UploadState extends PlayerState {
  state: "upload";
  round: number;
  rounds: number;
  roundTimerSeconds: number;
  gameMode: GameMode;
  finishedPlayers?: PlayerInfo[];
}

function isUploadState(playerState: PlayerState): playerState is UploadState {
  return playerState.state === "upload";
}

interface DrawState extends PlayerState {
  state: "draw";
  text: string;
  /** Photo to redraw (Picture Perfect mode) — shown instead of the text prompt */
  referenceImageSrc?: string | null;
  textWriter: PlayerInfo;
  round: number;
  rounds: number;
  roundTimerSeconds: number;
  gameMode: GameMode;
  teamPartner?: PlayerInfo;
  /** TEAM mode: whether this player has already approved the team's drawing */
  teamSelfReady?: boolean;
  /** TEAM mode: whether the team partner has already approved the team's drawing */
  teamPartnerReady?: boolean;
  spectatorCount?: number;
  finishedPlayers?: PlayerInfo[];
}

function isDrawState(playerState: PlayerState): playerState is DrawState {
  return playerState.state === "draw";
}

interface HotPotatoDrawState extends PlayerState {
  state: "hotPotatoDraw";
  rotationNumber: number;
  totalRotations: number;
  intervalSeconds: number;
  initialCanvasUrl: string | null;
  gameMode: GameMode;
  spectatorCount?: number;
}

function isHotPotatoDrawState(playerState: PlayerState): playerState is HotPotatoDrawState {
  return playerState.state === "hotPotatoDraw";
}

interface WaitForRoundFinishState extends PlayerState {
  state: "waitForRoundFinish";
  waitingForPlayers: PlayerInfo[];
  isTypeRound: boolean;
  roundKind?: "upload" | "type" | "draw";
  roundChatMessages?: ChatMessage[];
  chatEnabled?: boolean;
}

function isWaitForRoundFinishState(
  playerState: PlayerState
): playerState is WaitForRoundFinishState {
  return playerState.state === "waitForRoundFinish";
}

interface StoriesState extends PlayerState {
  state: "stories";
  stories: StoryContent[];
  votesByStory: number[];
  rematchVoters?: PlayerInfo[];
  totalPlayers?: number;
  /** Set once the others have started a new game with "Play Again"; voting then joins that game */
  rematchGameId?: string | null;
}

function isStoriesState(playerState: PlayerState): playerState is StoriesState {
  return playerState.state === "stories";
}

interface RematchState extends PlayerState {
  state: "rematch";
  newGameId: string;
}

/** Join was rejected because another player in the lobby already uses that name */
interface NameTakenState extends PlayerState {
  state: "nameTaken";
  name: string;
}

function isNameTakenState(
  playerState: PlayerState
): playerState is NameTakenState {
  return playerState.state === "nameTaken";
}

interface SpectatorCurrentDrawing {
  player: PlayerInfo;
  prompt: string;
  promptImageSrc?: string;
  snapshotDataUrl?: string;
}

interface SpectatorState extends PlayerState {
  state: "spectator";
  round: number;
  rounds: number;
  players: PlayerInfo[];
  waitingForPlayers: PlayerInfo[];
  stories: StoryContent[];
  currentDrawings?: SpectatorCurrentDrawing[];
  roundChatMessages?: ChatMessage[];
  chatEnabled?: boolean;
}

function isSpectatorState(playerState: PlayerState): playerState is SpectatorState {
  return playerState.state === "spectator";
}

interface TeamStrokeMessage extends RemoteStroke {
  state: "teamStroke";
}

/** Sent by the server when somebody else drops out of the game; shown as a toast, not as a screen. */
interface PlayerLeftMessage extends PlayerState {
  state: "playerLeft";
  player: PlayerInfo;
  reason: string;
}

/** What each reason the server can send reads like in the toast. */
const PLAYER_LEFT_MESSAGES: Record<string, string> = {
  left: "left the game",
  disconnected: "lost connection",
  kicked: "was kicked from the lobby",
  banned: "was banned from the lobby",
};

/**
 * Sent when somebody who had lost connection mid-game is back — the counterpart of the "disconnected" message
 * above. Also shown as a toast rather than as a screen.
 */
interface PlayerRejoinedMessage extends PlayerState {
  state: "playerRejoined";
  player: PlayerInfo;
}

function isFinalState(newPlayerState: PlayerState) {
  return (
    newPlayerState.state === "unknownGame" ||
    newPlayerState.state === "alreadyStartedGame"
    // note: storiesState and spectator are NOT final — keep socket open to receive reactions/state updates
  );
}

interface Action {
  action: string;
  content?: {
    [key: string]: string | number | boolean;
  };
}

const Game = () => {
  const { gameId } = useParams();
  const navigate = useNavigate();
  const gameIdNotNull = gameId!;

  const [playerState, setPlayerState] = React.useState<PlayerState>({ state: "loading" });

  const [connectionError, setConnectionError] = React.useState(false);
  const [connectionStatus, setConnectionStatus] = React.useState<"connecting" | "connected" | "disconnected">("connecting");

  // Team mode: partner cursor position (canvas coordinates) and draw canvas ref
  const [partnerCursor, setPartnerCursor] = React.useState<{ x: number; y: number; name: string } | null>(null);
  const imageProviderRef = React.useRef<import("./DrawCanvas").ImageProvider | undefined>(undefined);
  // Team mode: round for which the server asked us (rather than our partner) to upload the team's drawing
  const [teamSubmitRound, setTeamSubmitRound] = React.useState<number | null>(null);
  // Team mode: track the current draw round so teamStroke messages include the correct round number
  const currentDrawRoundRef = React.useRef<number>(0);
  const sentCanvasRequestForRoundRef = React.useRef<number>(-1);

  const [reconnectCount, setReconnectCount] = React.useState(0);

  const {
    muted,
    toggleMute,
    playRoundStart,
    playUrgentTick,
    playUrgentStart,
    playTimerExpire,
    playSubmitSuccess,
    playRevealPop,
    playFanfare,
    playExplosionPop,
  } = useAudio();

  const prevStateRef = React.useRef("");
  React.useEffect(() => {
    const cur = playerState.state;
    const prev = prevStateRef.current;
    if ((cur === "type" || cur === "draw" || cur === "upload") && cur !== prev) {
      playRoundStart();
    }
    prevStateRef.current = cur;
  }, [playerState.state, playRoundStart]);

  /* The floating theme and mute badges sit in the bottom-right corner, which
     on a phone lands on top of the canvas and the tool panel. Flag the rounds
     they have to stay out of; App.css hides them there on small viewports
     only, so the lobby and the story screens keep them everywhere. */
  React.useEffect(() => {
    const cur = playerState.state;
    const inRound =
      cur === "type" || cur === "upload" || cur === "draw" || cur === "hotPotatoDraw";
    document.body.classList.toggle("in-round", inRound);
    return () => document.body.classList.remove("in-round");
  }, [playerState.state]);

  React.useEffect(() => () => clearToasts(), []);

  const socketRef = React.useRef<WebSocket | undefined>(undefined);

  const send = (action: Action) => {
    socketRef.current!.send(JSON.stringify(action));
  };

  React.useEffect(() => {
    const wsProtocol =
      window.location.protocol === "https:" ? "wss://" : "ws://";
    const wsUrl = `${wsProtocol}${window.location.host}/api/websocket`;
    console.log("Connecting to websocket " + wsUrl);
    const socket = new WebSocket(wsUrl);
    socketRef.current = socket;
    let closed = false;

    setConnectionStatus("connecting");
    setTeamSubmitRound(null);

    socket.onopen = () => {
      console.log("Websocket opened. Sending access action.");
      setConnectionStatus("connected");

      send({
        action: "access",
        content: {
          gameId: gameIdNotNull,
          playerId: getPlayerId(),
        },
      });
    };

    socket.onmessage = (messageEvent) => {
      const msg: PlayerState = JSON.parse(messageEvent.data);
      if (msg.state === "rematch") {
        const rematch = msg as unknown as RematchState;
        navigate("/g/" + rematch.newGameId);
        return;
      }
      if (msg.state === "teamStroke") {
        const seg = msg as unknown as TeamStrokeMessage;
        imageProviderRef.current?.applyRemoteStroke(seg);
        if (seg.x1 != null && seg.y1 != null) {
          setPartnerCursor({ x: seg.x1, y: seg.y1, name: seg.fromPlayer });
        }
        return;
      }
      if (msg.state === "teamCanvasRequest") {
        handleTeamCanvasRequest();
        return;
      }
      if (msg.state === "teamSubmit") {
        const submitMsg = msg as unknown as { state: string; round: number };
        setTeamSubmitRound(submitMsg.round);
        return;
      }
      if (msg.state === "playerLeft") {
        const { player, reason } = msg as PlayerLeftMessage;
        pushToast({
          kind: "playerLeft",
          face: player.face,
          title: player.name,
          message: PLAYER_LEFT_MESSAGES[reason] ?? PLAYER_LEFT_MESSAGES.left,
          tone: "magenta",
        });
        return;
      }
      if (msg.state === "playerRejoined") {
        const { player } = msg as PlayerRejoinedMessage;
        pushToast({
          kind: "playerRejoined",
          face: player.face,
          title: player.name,
          message: "is back in the game",
          tone: "cyan",
        });
        return;
      }
      if (msg.state === "teamCanvasSync") {
        const syncMsg = msg as unknown as { state: string; imageDataUrl: string };
        imageProviderRef.current?.loadImageDataURL(syncMsg.imageDataUrl);
        return;
      }
      if (isFinalState(msg)) {
        closeSocket();
      }
      setPlayerState(msg);
    };

    socket.onerror = (error) => {
      if (!closed) {
        console.log("Websocket error", error);
        setConnectionStatus("disconnected");
        setConnectionError(true);
      }
    };
    socket.onclose = (closeEvent) => {
      if (!closed) {
        console.log("Websocket closed", closeEvent);
        setConnectionStatus("disconnected");
        setConnectionError(true);
      }
    };

    const closeSocket = () => {
      console.log("Disconnecting from websocket");
      closed = true;
      socket.close();
    };

    return () => {
      closeSocket();
    };
  }, [gameIdNotNull, reconnectCount]);

  // Keep currentDrawRoundRef in sync, and on entering a team draw round request the partner's canvas
  React.useEffect(() => {
    if (!isDrawState(playerState)) return;
    currentDrawRoundRef.current = playerState.round;
    if ((playerState.gameMode ?? "CLASSIC") !== "TEAM") return;
    if (sentCanvasRequestForRoundRef.current === playerState.round) return;
    sentCanvasRequestForRoundRef.current = playerState.round;
    // Small delay to ensure DrawCanvas has mounted and imageProviderRef is set
    const timer = setTimeout(() => {
      socketRef.current?.send(JSON.stringify({
        action: "teamCanvasRequest",
        content: { round: playerState.round },
      }));
    }, 300);
    return () => clearTimeout(timer);
  }, [playerState]);

  // Auto-rejoin if we have saved name/face in localStorage
  React.useEffect(() => {
    if (playerState.state !== "join") return;
    const savedName = (window.localStorage.getItem("name") ?? "").trim();
    const savedFace = window.localStorage.getItem("face") ?? "A";
    if (!savedName) return;
    socketRef.current!.send(
      JSON.stringify({
        action: "join",
        content: {
          gameId: gameIdNotNull,
          playerId: getPlayerId(),
          name: savedName,
          face: savedFace,
          device: getDeviceType(),
        },
      })
    );
  }, [playerState.state, gameIdNotNull]);

  const handleDrawDone = React.useCallback((image: Blob) => {
    socketRef.current!.send(image);
  }, []);

  const handleStrokeSegment = React.useCallback((seg: StrokeSegment) => {
    socketRef.current?.send(JSON.stringify({
      action: "teamStroke",
      content: { ...seg, round: currentDrawRoundRef.current },
    }));
  }, []);

  const handleTeamCanvasRequest = React.useCallback(() => {
    const dataUrl = imageProviderRef.current?.getImageDataURL();
    if (!dataUrl) return;
    socketRef.current?.send(JSON.stringify({
      action: "teamCanvasSync",
      content: { round: currentDrawRoundRef.current, imageDataUrl: dataUrl },
    }));
  }, []);

  const handleTeamReady = React.useCallback((ready: boolean) => {
    socketRef.current?.send(JSON.stringify({
      action: "teamReady",
      content: { round: currentDrawRoundRef.current, ready },
    }));
  }, []);

  const handleSendReplay = React.useCallback((round: number, frames: string[]) => {
    socketRef.current!.send(JSON.stringify({
      action: "drawingReplay",
      content: { round, frames },
    }));
  }, []);

  const handleSpectatorSnapshot = React.useCallback((dataUrl: string) => {
    socketRef.current?.send(JSON.stringify({
      action: "spectatorSnapshot",
      content: { round: currentDrawRoundRef.current, imageDataUrl: dataUrl },
    }));
  }, []);

  const handleSettingsChange = React.useCallback((settings: GameSettings) => {
    send({
      action: "settings",
      content: {
        maxPlayers: settings.maxPlayers,
        roundTimerSeconds: settings.roundTimerSeconds,
        chatEnabled: settings.chatEnabled,
        isPublic: settings.isPublic,
        gameMode: settings.gameMode,
        hotPotatoIntervalSeconds: settings.hotPotatoIntervalSeconds,
        hotPotatoTotalSeconds: settings.hotPotatoTotalSeconds,
      },
    });
  }, []);

  const sendChat = React.useCallback((text: string) => {
    send({ action: "chat", content: { text } });
  }, []);

  const sendRoundChat = React.useCallback((text: string) => {
    send({ action: "roundChat", content: { text } });
  }, []);

  const sendKick = React.useCallback((playerName: string) => {
    send({ action: "kick", content: { playerName } });
  }, []);

  const sendBan = React.useCallback((playerName: string) => {
    send({ action: "ban", content: { playerName } });
  }, []);

  const getComponentForState = () => {
    if (playerState.state === "loading") {
      return <LoadingGame />;
    } else if (playerState.state === "join" || isNameTakenState(playerState)) {
      const handleJoinDone = (face: string, name: string) => {
        send({
          action: "join",
          content: {
            gameId: gameIdNotNull,
            playerId: getPlayerId(),
            name,
            face,
            device: getDeviceType(),
          },
        });
      };

      return (
        <Join
          handleDone={handleJoinDone}
          takenName={isNameTakenState(playerState) ? playerState.name : undefined}
        />
      );
    } else if (isWaitForPlayersState(playerState)) {
      const handleStartGame = (settings: GameSettings) => {
        send({
          action: "start",
          content: {
            roundTimerSeconds: settings.roundTimerSeconds,
            maxPlayers: settings.maxPlayers,
          },
        });
      };

      return (
        <WaitForPlayersScreen
          gameId={gameIdNotNull}
          players={playerState.players}
          chatEnabled={playerState.chatEnabled}
          chatMessages={playerState.chatMessages}
          handleStart={handleStartGame}
          handleSettingsChange={handleSettingsChange}
          onSendMessage={sendChat}
          onKickPlayer={sendKick}
          onBanPlayer={sendBan}
        />
      );
    } else if (isWaitForGameStartState(playerState)) {
      return (
        <WaitForGameStartScreen
          players={playerState.players}
          chatEnabled={playerState.chatEnabled}
          chatMessages={playerState.chatMessages}
          onSendMessage={sendChat}
          gameMode={playerState.gameMode ?? "CLASSIC"}
          hotPotatoIntervalSeconds={playerState.hotPotatoIntervalSeconds}
          hotPotatoTotalSeconds={playerState.hotPotatoTotalSeconds}
        />
      );
    } else if (isTypeState(playerState)) {
      const handleTypeDone = (text: string) => {
        send({ action: "type", content: { text } });
      };

      return (
        <Type
          round={playerState.round}
          rounds={playerState.rounds}
          drawingSrc={playerState.drawingSrc}
          artist={playerState.artist}
          roundTimerSeconds={playerState.roundTimerSeconds ?? 0}
          gameMode={playerState.gameMode ?? "CLASSIC"}
          teamPartner={playerState.teamPartner}
          handleDone={handleTypeDone}
          onSubmit={playSubmitSuccess}
          onUrgentStart={playUrgentStart}
          onTick={playUrgentTick}
          onTimerExpire={playTimerExpire}
        />
      );
    } else if (isUploadState(playerState)) {
      return (
        <Upload
          round={playerState.round}
          rounds={playerState.rounds}
          roundTimerSeconds={playerState.roundTimerSeconds ?? 0}
          handleDone={handleDrawDone}
          onSubmit={playSubmitSuccess}
          onUrgentStart={playUrgentStart}
          onTick={playUrgentTick}
          onTimerExpire={playTimerExpire}
          cacheKey={`upload-${gameIdNotNull}`}
        />
      );
    } else if (isDrawState(playerState)) {
      const isTeam = (playerState.gameMode ?? "CLASSIC") === "TEAM";
      return (
        <Draw
          text={playerState.text}
          referenceImageSrc={playerState.referenceImageSrc ?? undefined}
          textWriter={playerState.textWriter}
          round={playerState.round}
          rounds={playerState.rounds}
          roundTimerSeconds={playerState.roundTimerSeconds ?? 0}
          gameMode={playerState.gameMode ?? "CLASSIC"}
          handleDone={handleDrawDone}
          onSubmit={playSubmitSuccess}
          onUrgentStart={playUrgentStart}
          onTick={playUrgentTick}
          onTimerExpire={playTimerExpire}
          onSendReplay={handleSendReplay}
          onStrokeSegment={isTeam ? handleStrokeSegment : undefined}
          onTeamSync={isTeam ? handleTeamCanvasRequest : undefined}
          teamPartner={isTeam ? playerState.teamPartner : undefined}
          teamSelfReady={playerState.teamSelfReady}
          teamPartnerReady={playerState.teamPartnerReady}
          onTeamReady={isTeam ? handleTeamReady : undefined}
          teamSubmitRequested={isTeam && teamSubmitRound === playerState.round}
          cacheKey={`draw-${gameIdNotNull}-r${playerState.round}`}
          partnerCursor={isTeam ? partnerCursor : null}
          imageProviderRef={isTeam ? imageProviderRef : undefined}
          spectatorCount={playerState.spectatorCount}
          onSpectatorSnapshot={playerState.spectatorCount ? handleSpectatorSnapshot : undefined}
          finishedPlayers={playerState.finishedPlayers}
        />
      );
    } else if (isHotPotatoDrawState(playerState)) {
      return (
        <Draw
          key={`hp-${playerState.rotationNumber}`}
          text=""
          textWriter={{ name: "", face: "A", isCreator: false }}
          round={playerState.rotationNumber}
          rounds={playerState.totalRotations}
          roundTimerSeconds={playerState.intervalSeconds}
          gameMode={playerState.gameMode ?? "HOT_POTATO"}
          handleDone={handleDrawDone}
          onSubmit={playSubmitSuccess}
          onUrgentStart={playUrgentStart}
          onTick={playUrgentTick}
          onTimerExpire={playTimerExpire}
          onSendReplay={handleSendReplay}
          initialImageUrl={playerState.initialCanvasUrl ?? undefined}
          cacheKey={`hp-${gameIdNotNull}-r${playerState.rotationNumber}`}
          spectatorCount={playerState.spectatorCount}
        />
      );
    } else if (isWaitForRoundFinishState(playerState)) {
      return (
        <WaitForRoundFinished
          roundKind={playerState.roundKind ?? (playerState.isTypeRound ? "type" : "draw")}
          waitingForPlayers={playerState.waitingForPlayers}
        />
      );
    } else if (isStoriesState(playerState)) {
      const handleLikeDrawing = (storyIndex: number, elementIndex: number, reaction: string) => {
        send({ action: "rateDrawing", content: { storyIndex, roundIndex: elementIndex, reaction } });
      };
      const handleRematch = () => {
        send({ action: "rematch" });
      };
      return (
        <GameFinished
          stories={playerState.stories}
          onReveal={playRevealPop}
          onFanfare={playFanfare}
          onExplosion={playExplosionPop}
          onLikeDrawing={handleLikeDrawing}
          onRematch={handleRematch}
          onMainMenu={() => navigate("/")}
          onViewGallery={() => navigate(`/g/${gameIdNotNull}/gallery`)}
          rematchVoters={playerState.rematchVoters}
          totalPlayers={playerState.totalPlayers}
          rematchStarted={!!playerState.rematchGameId}
        />
      );
    } else if (isSpectatorState(playerState)) {
      return (
        <SpectatorView
          round={playerState.round}
          rounds={playerState.rounds}
          players={playerState.players}
          waitingForPlayers={playerState.waitingForPlayers}
          stories={playerState.stories}
          currentDrawings={playerState.currentDrawings}
          roundChatMessages={playerState.roundChatMessages ?? []}
          chatEnabled={playerState.chatEnabled ?? true}
          onSendRoundChat={sendRoundChat}
        />
      );
    } else if (playerState.state === "kicked") {
      return (
        <Message>
          You have been kicked from the lobby.{" "}
          <KickedLink onClick={() => navigate("/")}>Go back home</KickedLink>
        </Message>
      );
    } else if (playerState.state === "banned") {
      return (
        <Message>
          You have been banned from this lobby.{" "}
          <KickedLink onClick={() => navigate("/")}>Go back home</KickedLink>
        </Message>
      );
    } else if (playerState.state === "alreadyStartedGame") {
      return (
        <Message>
          Sorry, the game is full or has already started. You will see the
          created stories once that game is finished.
        </Message>
      );
    } else {
      // unknown game
      return (
        <Message>
          Sorry, the game code <em>{gameIdNotNull}</em> was not found.
        </Message>
      );
    }
  };

  const handleReconnect = () => {
    setConnectionError(false);
    setReconnectCount(reconnectCount + 1);
  };

  const showMuteButton =
    playerState.state !== "loading" &&
    playerState.state !== "join" &&
    playerState.state !== "nameTaken";

  return (
    <>
      <ConnectionLostErrorDialog
        show={connectionError}
        handleReconnect={handleReconnect}
      />
      {getComponentForState()}
      <ToastStack />
      {showMuteButton && (
        <MuteButton
          className="FloatingBadge"
          onClick={toggleMute}
          title={muted ? "Unmute sounds" : "Mute sounds"}
        >
          <ThemedIcon name={muted ? "volumeOff" : "volumeOn"} label={null} />
        </MuteButton>
      )}
      {ReactDOM.createPortal(
        <ConnDot
          $status={connectionStatus}
          title={
            connectionStatus === "connected" ? "Connected" :
            connectionStatus === "connecting" ? "Connecting…" : "Disconnected"
          }
        />,
        document.body
      )}
    </>
  );
};

export default Game;

const WaitForRoundFinished = ({
  roundKind,
  waitingForPlayers,
}: {
  roundKind: "upload" | "type" | "draw";
  waitingForPlayers: PlayerInfo[];
}) => {
  const roundAction = roundKind === "upload" ? "uploading" : roundKind === "type" ? "typing" : "drawing";
  const waitingForPlayersText = waitingForPlayers.map((p) => p.name).join(", ");

  return (
    <BigLogoScreen>
      <WaitMessage>
        {`Waiting for other players to finish ${roundAction}:`}
        <br />
        {waitingForPlayersText}
      </WaitMessage>
    </BigLogoScreen>
  );
};

const WaitMessage = styled.div`
  margin-bottom: 2vmin;
  animation: ${fadeUp} 0.4s ease-out;
`;

const GameFinished = ({
  stories,
  onReveal,
  onFanfare,
  onExplosion,
  onLikeDrawing,
  onRematch,
  onMainMenu,
  onViewGallery,
  rematchVoters,
  totalPlayers,
  rematchStarted,
}: {
  stories: StoryContent[];
  onReveal?: () => void;
  onFanfare?: () => void;
  onExplosion?: () => void;
  onLikeDrawing?: (storyIndex: number, elementIndex: number, reaction: string) => void;
  onRematch?: () => void;
  onMainMenu?: () => void;
  onViewGallery?: () => void;
  rematchVoters?: PlayerInfo[];
  totalPlayers?: number;
  rematchStarted?: boolean;
}) => {
  const [showStories, setShowStories] = React.useState(false);

  if (!showStories) {
    return (
      <GameFinishedAnimation
        handleShowStories={() => setShowStories(true)}
        onFanfare={onFanfare}
        onExplosion={onExplosion}
      />
    );
  } else {
    return (
      <Stories
        stories={stories}
        onReveal={onReveal}
        onLikeDrawing={onLikeDrawing}
        onRematch={onRematch}
        onMainMenu={onMainMenu}
        onViewGallery={onViewGallery}
        rematchVoters={rematchVoters}
        totalPlayers={totalPlayers}
        rematchStarted={rematchStarted}
      />
    );
  }
};

const MuteButton = styled.button`
  position: fixed;
  bottom: 2vmin;
  right: 10vmin;
  z-index: 100;
  background: rgba(var(--cyber-bg-deep-rgb), 0.85);
  border: 1.5px solid rgba(var(--cyber-cyan-rgb), 0.4);
  color: var(--cyber-cyan);
  border-radius: 50%;
  width: 6vmin;
  height: 6vmin;
  min-width: 36px;
  min-height: 36px;
  font-size: 3vmin;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  backdrop-filter: blur(4px);
  transition: border-color 0.2s, box-shadow 0.2s, transform 0.15s;
  animation: ${muteIn} 0.4s cubic-bezier(0.34, 1.56, 0.64, 1);

  & .ThemedIcon {
    width: 50%;
    height: 50%;
  }

  &:hover {
    border-color: var(--cyber-cyan);
    box-shadow: 0 0 10px rgba(var(--cyber-cyan-rgb), 0.4);
    transform: scale(1.1);
  }

  &:active {
    transform: scale(0.9);
  }
`;

const Message = ({ children }: { children: React.ReactNode }) => {
  return <BigLogoScreen>{children}</BigLogoScreen>;
};

const KickedLink = styled.span`
  color: var(--cyber-cyan);
  text-decoration: underline;
  cursor: pointer;
`;

const LoadingText = styled.div`
  color: var(--cyber-cyan);
  text-shadow: var(--cyber-glow);
  font-size: 2.5vmin;
  text-transform: uppercase;
  letter-spacing: 0.32em;
  animation: ${scanPulse} 1.5s ease-in-out infinite;
`;

const LoadingGame = () => (
  <BigLogoScreen>
    <LoadingText>Connecting…</LoadingText>
  </BigLogoScreen>
);

const ConnDot = styled.div<{ $status: "connecting" | "connected" | "disconnected" }>`
  position: fixed;
  top: 8px;
  right: 8px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  z-index: 1000;
  pointer-events: none;
  background: ${({ $status }) =>
    $status === "connected" ? "var(--cyber-green)" :
    $status === "connecting" ? "var(--cyber-yellow)" : "var(--cyber-magenta)"};
  box-shadow: ${({ $status }) =>
    $status === "connected" ? "0 0 6px var(--cyber-green)" :
    $status === "connecting" ? "0 0 6px var(--cyber-yellow)" : "0 0 6px var(--cyber-magenta)"};
  ${({ $status }) => $status !== "connected" && css`
    animation: ${connPulse} 0.75s ease-in-out infinite;
  `}
`;

