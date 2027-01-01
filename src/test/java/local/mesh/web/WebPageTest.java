package local.mesh.web;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import local.mesh.radio.NodeDb;
import local.mesh.radio.StatusNote;
import org.junit.jupiter.api.Test;
import org.meshtastic.proto.MeshProtos.NodeInfo;
import org.meshtastic.proto.MeshProtos.Position;
import org.meshtastic.proto.MeshProtos.User;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

/** The page with no radio attached (mesh.enabled=false in tests). */
@QuarkusTest
class WebPageTest {

    @Inject
    NodeDb nodes;

    @Inject
    MessageLog log;

    @Inject
    StatusLog statusLog;

    @Test
    void loginRequired() {
        given().when().get("/").then().statusCode(401);
        given().auth().preemptive().basic("mesh", "wrong").when().get("/").then().statusCode(401);
    }

    @Test
    void pageRendersNodesAndMessagesEscaped() {
        nodes.update(NodeInfo.newBuilder()
                .setNum(0x11223344)
                .setUser(User.newBuilder().setLongName("<b>Sneaky</b>"))
                .setPosition(Position.newBuilder().setLatitudeI(407500000).setLongitudeI(-739900000).setPrecisionBits(13))
                .build());
        log.add(new MessageView(42, 1_766_000_000_000L, "!11223344", "<b>Sneaky</b>", "^all", "LongFast",
                0, "LongFast", "hi </script><script>alert(1)</script>", false, false, false, false, 2, 5.8f, -46, null, null));
        log.add(new MessageView(43, 1_766_000_060_000L, "!00000001", "you", "^all", "LongFast",
                0, "LongFast", "anyone out there?", true, false, false, false, null, null, null,
                MessageView.FAILED, "no relay heard"));

        given().auth().preemptive().basic("mesh", "test-password")
                .when().get("/")
                .then().statusCode(200)
                .body(containsString("&lt;b&gt;Sneaky&lt;/b&gt;"))
                .body(containsString("hi &lt;/script&gt;"))
                .body(containsString("40.7500, -73.9900 ±2.9 km"))
                .body(containsString("data-status=\"failed\" data-note=\"no relay heard\""))
                .body(containsString("2 hops · last leg SNR 5.8 dB · RSSI -46 dBm"))
                .body(not(containsString("<b>Sneaky</b>")))
                .body(containsString("\\u003cb>Sneaky")); // inline JSON can't close the script tag
    }

    @Test
    void sendValidation() {
        send("{\"to\":\"ch:0\",\"text\":\"   \"}").statusCode(400).body(equalTo("Message is empty"));
        send("{\"to\":\"ch:0\",\"text\":\"" + "x".repeat(201) + "\"}").statusCode(400).body(containsString("limit is 200"));
        send("{\"to\":\"node:!zz\",\"text\":\"hi\"}").statusCode(400).body(containsString("Not a valid recipient"));
        send("{\"to\":\"elsewhere\",\"text\":\"hi\"}").statusCode(400);
        // valid DM, but no radio in tests
        send("{\"to\":\"node:!1234abcd\",\"text\":\"hi\"}").statusCode(503);
    }

    @Test
    void statusLogListsNotesAndThrottlesOwnTelemetry() {
        long t = System.currentTimeMillis();
        statusLog.add(new StatusNote(t, StatusNote.MESH, 0x11223344, "telemetry", "battery 94%", "direct · SNR -12.0 dB"));
        // our own telemetry: meshtasticd repeats it every minute; only the first in 10 minutes is kept
        statusLog.add(new StatusNote(t, StatusNote.MINE, 0, "radio stats", "sent 1 · first", null));
        statusLog.add(new StatusNote(t + 60_000, StatusNote.MINE, 0, "radio stats", "sent 2 · repeat", null));

        given().auth().preemptive().basic("mesh", "test-password")
                .when().get("/api/status-log")
                .then().statusCode(200)
                .body(containsString("\"nodeId\":\"!11223344\""))
                .body(containsString("battery 94%"))
                .body(containsString("sent 1 · first"))
                .body(not(containsString("sent 2 · repeat")));
    }

    @Test
    void tracerouteValidation() {
        trace("{\"to\":\"nope\"}").statusCode(400).body(equalTo("Not a node id"));
        trace("{\"to\":\"!1234abcd\"}").statusCode(503); // no radio in tests
    }

    @Test
    void sendNeedsJson() {
        given().auth().preemptive().basic("mesh", "test-password")
                .contentType(ContentType.URLENC).formParam("to", "ch:0").formParam("text", "hi")
                .when().post("/send")
                .then().statusCode(415);
    }

    private static io.restassured.response.ValidatableResponse trace(String json) {
        return given().auth().preemptive().basic("mesh", "test-password")
                .contentType(ContentType.JSON).body(json)
                .when().post("/traceroute")
                .then();
    }

    private static io.restassured.response.ValidatableResponse send(String json) {
        return given().auth().preemptive().basic("mesh", "test-password")
                .contentType(ContentType.JSON).body(json)
                .when().post("/send")
                .then();
    }
}
