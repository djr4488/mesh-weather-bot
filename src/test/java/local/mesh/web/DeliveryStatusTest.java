package local.mesh.web;

import local.mesh.radio.DeliveryUpdate;
import org.junit.jupiter.api.Test;

import static local.mesh.web.MessageView.DELIVERED;
import static local.mesh.web.MessageView.FAILED;
import static local.mesh.web.MessageView.RELAYED;
import static local.mesh.web.MessageView.SENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DeliveryStatusTest {

    private static final long ME = 0x00000001L;
    private static final long FRIEND = 0x1234abcdL;
    private static final long RELAY = 0x0a0b0c0dL;

    private static MessageView sent(boolean direct) {
        return new MessageView(77, 0, "!00000001", "you", direct ? "!1234abcd" : "^all",
                direct ? "Test Handheld" : "LongFast", 0, "LongFast", "hello", true, direct,
                direct, false, null, null, null, SENDING, null);
    }

    private static DeliveryUpdate report(long from, String error) {
        return new DeliveryUpdate(77, from, error);
    }

    @Test
    void channelMessageHeardRebroadcastIsRelayed() {
        MessageView m = MessageLog.apply(sent(false), report(ME, "NONE"), ME);
        assertEquals(RELAYED, m.delivery());
        assertNull(m.deliveryNote());
    }

    @Test
    void channelMessageNobodyRelayed() {
        MessageView m = MessageLog.apply(sent(false), report(ME, "MAX_RETRANSMIT"), ME);
        assertEquals(FAILED, m.delivery());
        assertEquals("no relay heard", m.deliveryNote());
    }

    @Test
    void lateFailureDoesNotUndoARelay() {
        MessageView relayed = MessageLog.apply(sent(false), report(ME, "NONE"), ME);
        assertEquals(RELAYED, MessageLog.apply(relayed, report(ME, "MAX_RETRANSMIT"), ME).delivery());
    }

    @Test
    void dmAckFromRecipientIsDelivered() {
        MessageView relayed = MessageLog.apply(sent(true), report(ME, "NONE"), ME);
        assertEquals(RELAYED, relayed.delivery());
        MessageView delivered = MessageLog.apply(relayed, report(FRIEND, "NONE"), ME);
        assertEquals(DELIVERED, delivered.delivery());
        // nothing afterwards changes a confirmed delivery
        assertEquals(DELIVERED, MessageLog.apply(delivered, report(ME, "MAX_RETRANSMIT"), ME).delivery());
    }

    @Test
    void dmAckFromSomeoneElseIsOnlyRelayed() {
        assertEquals(RELAYED, MessageLog.apply(sent(true), report(RELAY, "NONE"), ME).delivery());
    }

    @Test
    void dmFailuresExplainThemselves() {
        assertEquals("no acknowledgment after retries",
                MessageLog.apply(sent(true), report(ME, "MAX_RETRANSMIT"), ME).deliveryNote());
        assertEquals("we don't have that node's key yet",
                MessageLog.apply(sent(true), report(ME, "PKI_UNKNOWN_PUBKEY"), ME).deliveryNote());
        assertEquals("some new error", MessageLog.failureText("SOME_NEW_ERROR", true));
    }
}
