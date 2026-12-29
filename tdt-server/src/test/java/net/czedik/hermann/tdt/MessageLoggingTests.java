package net.czedik.hermann.tdt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import net.czedik.hermann.tdt.playerstate.TeamCanvasSyncEvent;

/** Messages can embed whole images as base64, which must not end up in the log. */
@ExtendWith(OutputCaptureExtension.class)
class MessageLoggingTests {

    private static final String IMAGE = "data:image/png;base64,SOMEIMAGEDATA";

    private static WebSocketSession session() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("session1");
        return session;
    }

    @Test
    void sentStatesAreLoggedWithoutContent(CapturedOutput output) {
        new Client(session()).send(new TeamCanvasSyncEvent(IMAGE, 2, "Alice"));

        assertTrue(output.getAll().contains("teamCanvasSync"));
        assertFalse(output.getAll().contains("SOMEIMAGEDATA"));
    }

    @Test
    void receivedMessagesAreLoggedWithoutContent(CapturedOutput output) throws Exception {
        WebSocketHandler handler = new WebSocketHandler(mock(GameManager.class), 1000);
        WebSocketSession session = session();
        handler.afterConnectionEstablished(session);

        handler.handleTextMessage(session, new TextMessage(
                "{\"action\":\"teamCanvasSync\",\"content\":{\"round\":2,\"imageDataUrl\":\"" + IMAGE + "\"}}"));

        assertTrue(output.getAll().contains("teamCanvasSync"));
        assertFalse(output.getAll().contains("SOMEIMAGEDATA"));
    }
}
