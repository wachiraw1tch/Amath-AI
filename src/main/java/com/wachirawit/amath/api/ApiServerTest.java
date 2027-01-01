package com.wachirawit.amath.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * End-to-end integration test for A-Math Studio's embedded Javalin REST API server.
 * Spins up Javalin on an ephemeral port (port = 0), verifies /api/health, /api/bots,
 * CORS headers, game creation against ORCA & ABACUS (bot-first), invalid play -> HTTP 400,
 * pass + MoveCoach + Orca reply telemetry, exchange, and clean shutdown.
 */
public class ApiServerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        System.out.println("=== A-Math Studio REST API Server Test Suite ===");
        ApiServer server = new ApiServer();
        server.start(0); // ephemeral port
        int port = server.getPort();
        String baseUrl = "http://localhost:" + port;
        System.out.println("Started Javalin on ephemeral port: " + port);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        try {
            testHealthAndCors(client, baseUrl);
            testBotsCatalog(client, baseUrl);
            String orcaGameId = testCreateGameAgainstOrca(client, baseUrl);
            testGetGameAndNotFound(client, baseUrl, orcaGameId);
            testInvalidPlayReturns400AndKeepsRackIntact(client, baseUrl, orcaGameId);
            testPassTriggersCoachAndOrcaReply(client, baseUrl, orcaGameId);
            testExchangeTriggersOrcaReply(client, baseUrl, orcaGameId);
            testBotFirstOpeningTurn(client, baseUrl);

            System.out.println("\nALL API SERVER TESTS PASSED!");
        } finally {
            server.stop();
            System.out.println("Javalin server stopped cleanly.");
        }
    }

    private static void testHealthAndCors(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 1: GET /api/health + CORS ---");
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/health"))
                .header("Origin", "http://localhost:5173")
                .GET()
                .build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());

        assertTrue(resp.statusCode() == 200, "Expected 200 from /api/health, got " + resp.statusCode());
        String corsOrigin = resp.headers().firstValue("access-control-allow-origin").orElse("");
        assertTrue("http://localhost:5173".equals(corsOrigin),
                "Expected CORS header for http://localhost:5173, got '" + corsOrigin + "'");

        JsonNode json = MAPPER.readTree(resp.body());
        assertTrue("ok".equals(json.get("status").asText()), "Expected status=ok");
        assertTrue(json.get("engines").size() == 3, "Expected 3 engines in health response");
        assertTrue("Abacus 1.0".equals(json.get("engines").get(0).asText()), "Engine 0 mismatch");
        assertTrue("Orca 1.0".equals(json.get("engines").get(1).asText()), "Engine 1 mismatch");
        assertTrue("Taipan 2.0".equals(json.get("engines").get(2).asText()), "Engine 2 mismatch");
        System.out.println("PASS Test 1: " + resp.body());
    }

    private static void testBotsCatalog(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 2: GET /api/bots ---");
        HttpResponse<String> resp = sendGet(client, baseUrl + "/api/bots");
        assertTrue(resp.statusCode() == 200, "Expected 200 from /api/bots");

        JsonNode arr = MAPPER.readTree(resp.body());
        assertTrue(arr.isArray() && arr.size() == 3, "Expected 3 bots in catalog");
        for (JsonNode bot : arr) {
            assertTrue(!bot.get("id").asText().isEmpty(), "Bot id empty");
            assertTrue(!bot.get("name").asText().isEmpty(), "Bot name empty");
            assertTrue(!bot.get("badge").asText().isEmpty(), "Bot badge empty");
            assertTrue(!bot.get("tagline").asText().isEmpty(), "Bot tagline empty");
            assertTrue(!bot.get("description").asText().isEmpty(), "Bot description empty");
            assertTrue(bot.get("accentColor").asText().startsWith("#"), "Bot accentColor invalid");
            assertTrue(!bot.get("difficulty").asText().isEmpty(), "Bot difficulty empty");
        }
        System.out.println("PASS Test 2: Returned 3 complete bot roster cards.");
    }

    private static String testCreateGameAgainstOrca(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 3: POST /api/games (ORCA, PLAYER first, coachEnabled=true) ---");
        String body = "{\"botProfile\":\"ORCA\",\"firstMover\":\"PLAYER\",\"coachEnabled\":true}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/games", body);
        assertTrue(resp.statusCode() == 201, "Expected 201 from POST /api/games, got " + resp.statusCode());

        JsonNode state = MAPPER.readTree(resp.body());
        String gameId = state.get("gameId").asText();
        assertTrue(gameId != null && !gameId.isBlank(), "gameId must be non-empty");
        assertTrue("ORCA".equals(state.get("bot").get("id").asText()), "Expected bot.id=ORCA");
        assertTrue("Orca 1.0".equals(state.get("bot").get("name").asText()), "Expected bot.name=Orca 1.0");
        assertTrue("#00695C".equals(state.get("bot").get("accentColor").asText()), "Expected Orca accentColor");
        assertTrue("PLAYING".equals(state.get("status").asText()), "Expected status=PLAYING");
        assertTrue(state.get("isPlayerTurn").asBoolean(), "Expected isPlayerTurn=true");
        assertTrue(state.get("board").size() == 15 && state.get("board").get(0).size() == 15, "Expected 15x15 board");
        assertTrue("START".equals(state.get("board").get(7).get(7).get("multiplier").asText()), "Center (7,7) must be START");
        assertTrue("3E".equals(state.get("board").get(0).get(0).get("multiplier").asText()), "(0,0) must be 3E");
        assertTrue(state.get("playerRack").size() == 8, "Expected 8 tiles in playerRack");
        assertTrue(state.get("tilesInBag").asInt() == 84, "Expected 84 tilesInBag");
        assertTrue(state.get("botRackCount").asInt() == 8, "Expected 8 botRackCount");
        assertTrue(state.get("unseenCounts").size() >= 25, "Expected full unseenCounts map");
        assertTrue(state.get("winChanceHistory").size() == 1, "Expected initial winChanceHistory point");
        System.out.println("PASS Test 3: Created ORCA game session " + gameId);
        return gameId;
    }

    private static void testGetGameAndNotFound(HttpClient client, String baseUrl, String gameId) throws Exception {
        System.out.println("\n--- Test 4: GET /api/games/{id} + 404 check ---");
        HttpResponse<String> ok = sendGet(client, baseUrl + "/api/games/" + gameId);
        assertTrue(ok.statusCode() == 200, "Expected 200 for existing gameId");
        JsonNode state = MAPPER.readTree(ok.body());
        assertTrue(gameId.equals(state.get("gameId").asText()), "gameId mismatch on GET");

        HttpResponse<String> missing = sendGet(client, baseUrl + "/api/games/does-not-exist");
        assertTrue(missing.statusCode() == 404, "Expected 404 for unknown gameId, got " + missing.statusCode());
        System.out.println("PASS Test 4: Existing session fetched (200) and unknown session rejected (404).");
    }

    private static void testInvalidPlayReturns400AndKeepsRackIntact(HttpClient client, String baseUrl, String gameId) throws Exception {
        System.out.println("\n--- Test 5: POST /api/games/{id}/play (invalid move -> HTTP 400) ---");
        JsonNode before = MAPPER.readTree(sendGet(client, baseUrl + "/api/games/" + gameId).body());

        // Single tile placed at (0,0) on an empty board -> invalid opening move
        String badPayload = "{\"placements\":[{\"row\":0,\"col\":0,\"rackIndex\":0,\"blankSymbol\":\"1\"}]}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/games/" + gameId + "/play", badPayload);
        assertTrue(resp.statusCode() == 400, "Expected HTTP 400 for invalid play, got " + resp.statusCode());

        JsonNode err = MAPPER.readTree(resp.body());
        assertTrue(!err.get("error").asText().isEmpty(), "Error message (EN) must be present");
        assertTrue(!err.get("errorTh").asText().isEmpty(), "Error message (TH) must be present");

        JsonNode after = MAPPER.readTree(sendGet(client, baseUrl + "/api/games/" + gameId).body());
        assertTrue(before.get("playerRack").equals(after.get("playerRack")),
                "Player rack must remain completely unchanged after 400 invalid play");
        assertTrue(after.get("board").get(0).get(0).get("tile").isNull(),
                "Board cell (0,0) must remain empty after 400 invalid play");
        System.out.println("PASS Test 5: Invalid play rejected with HTTP 400 (" + err.get("error").asText() + ").");
    }

    private static void testPassTriggersCoachAndOrcaReply(HttpClient client, String baseUrl, String gameId) throws Exception {
        System.out.println("\n--- Test 6: POST /api/games/{id}/pass (Coach + Orca 1.0 reply & telemetry) ---");
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/games/" + gameId + "/pass", "");
        assertTrue(resp.statusCode() == 200, "Expected 200 from /pass, got " + resp.statusCode());

        JsonNode state = MAPPER.readTree(resp.body());
        assertTrue(!state.get("lastCoachEval").isNull(), "Coach eval must be populated after player pass");
        assertTrue(!state.get("lastCoachEval").get("verdict").asText().isEmpty(), "Coach verdict must be present");
        assertTrue(state.get("playerStats").get("turns").asInt() == 1, "Expected playerStats.turns == 1");
        assertTrue(state.get("playerStats").get("analyzedTurns").asInt() == 1, "Expected analyzedTurns == 1");

        JsonNode tel = state.get("lastBotTelemetry");
        assertTrue(tel != null && !"READY".equals(tel.get("phase").asText()),
                "Bot telemetry phase should update after Orca moves, got " + tel);
        assertTrue(tel.get("thinkMs").asDouble() >= 0.0, "Bot telemetry thinkMs must be >= 0");
        assertTrue(!tel.get("label").asText().isEmpty(), "Bot telemetry label must be non-empty");
        assertTrue(state.get("moveHistory").size() >= 2, "Expected >= 2 entries in moveHistory (player pass + Orca reply)");
        assertTrue(state.get("winChanceHistory").size() >= 3, "Expected >= 3 points in winChanceHistory");
        System.out.printf("PASS Test 6: Orca replied | Telemetry: %s | Summary: %s%n",
                tel.get("label").asText(), tel.get("summary").asText());
    }

    private static void testExchangeTriggersOrcaReply(HttpClient client, String baseUrl, String gameId) throws Exception {
        System.out.println("\n--- Test 7: POST /api/games/{id}/exchange ---");
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/games/" + gameId + "/exchange", "{\"rackIndices\":[0,1]}");
        assertTrue(resp.statusCode() == 200, "Expected 200 from /exchange, got " + resp.statusCode());

        JsonNode state = MAPPER.readTree(resp.body());
        assertTrue(state.get("playerRack").size() == 8, "Player rack should be refilled to 8 tiles after exchange");
        assertTrue(state.get("playerStats").get("turns").asInt() == 2, "Expected playerStats.turns == 2");
        assertTrue(state.get("moveHistory").size() >= 4, "Expected >= 4 entries in moveHistory");
        System.out.println("PASS Test 7: Exchange succeeded and Orca replied cleanly.");
    }

    private static void testBotFirstOpeningTurn(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 8: POST /api/games (ABACUS, firstMover=BOT) ---");
        String body = "{\"botProfile\":\"ABACUS\",\"firstMover\":\"BOT\",\"coachEnabled\":false}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/games", body);
        assertTrue(resp.statusCode() == 201, "Expected 201 for bot-first game");

        JsonNode state = MAPPER.readTree(resp.body());
        assertTrue("Abacus 1.0".equals(state.get("bot").get("name").asText()), "Expected Abacus 1.0");
        assertTrue(state.get("isPlayerTurn").asBoolean(), "After bot opening move, it must be player's turn");
        assertTrue(state.get("moveHistory").size() == 1, "Expected 1 opening bot move in history");
        assertTrue("1-Ply Heuristic".equals(state.get("lastBotTelemetry").get("mode").asText()),
                "Expected 1-Ply Heuristic telemetry mode, got " + state.get("lastBotTelemetry").get("mode").asText());
        System.out.println("PASS Test 8: Abacus 1.0 played opening turn immediately ("
                + state.get("lastBotTelemetry").get("label").asText() + ").");
    }

    private static HttpResponse<String> sendGet(HttpClient client, String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> sendPost(HttpClient client, String url, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
