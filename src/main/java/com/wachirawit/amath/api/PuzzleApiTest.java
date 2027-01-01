package com.wachirawit.amath.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * End-to-end integration tests for A-Math Studio Puzzle Trainer REST API.
 * Verifies data/puzzles.jsonl loading, GET /api/puzzles, GET /api/puzzles/{id} (no solution leak),
 * POST /api/puzzles/{id}/hint (Level 1 & Level 2), and POST /api/puzzles/{id}/attempt
 * (invalid -> HTTP 400, valid non-optimal -> CLOSE/WRONG, exact solution -> SOLVED, ANTI_TRAP check).
 */
public class PuzzleApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        System.out.println("=== A-Math Studio Puzzle Trainer API Test Suite ===");
        ApiServer server = new ApiServer();
        server.start(0);
        int port = server.getPort();
        String baseUrl = "http://localhost:" + port;
        System.out.println("Started Javalin on ephemeral port: " + port);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        try {
            testListPuzzlesAndCategories(client, baseUrl);
            testGetPuzzleDetailNoSolutionLeak(client, baseUrl);
            testHintsLevel1AndLevel2(client, baseUrl);
            testInvalidAttemptReturns400(client, baseUrl);
            testMissedBingoReturnsNonSolvedNoLeak(client, baseUrl);
            testSolveHiddenBingoExact(client, baseUrl);
            testAntiTrapDetectsTrapMove(client, baseUrl);
            testSolveAntiTrapExact(client, baseUrl);
            testHardBingoCurationAndTags(client, baseUrl);

            System.out.println("\nALL PUZZLE API TESTS PASSED!");
        } finally {
            server.stop();
            System.out.println("Javalin server stopped cleanly.");
        }
    }

    private static void testListPuzzlesAndCategories(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 1: GET /api/puzzles + Category Filtering ---");
        HttpResponse<String> resp = sendGet(client, baseUrl + "/api/puzzles");
        assertTrue(resp.statusCode() == 200, "Expected 200 from /api/puzzles, got " + resp.statusCode());

        JsonNode arr = MAPPER.readTree(resp.body());
        assertTrue(arr.isArray() && arr.size() > 0, "Expected non-empty puzzle list from data/puzzles.jsonl");

        Set<String> seenCats = new HashSet<>();
        for (JsonNode item : arr) {
            seenCats.add(item.get("category").asText());
        }
        assertTrue(seenCats.contains("HIDDEN_BINGO"), "Missing HIDDEN_BINGO category");
        assertTrue(seenCats.contains("TACTICAL_BEST"), "Missing TACTICAL_BEST category");
        assertTrue(seenCats.contains("DOUBLE_BLANK"), "Missing DOUBLE_BLANK category");
        assertTrue(seenCats.contains("ANTI_TRAP"), "Missing ANTI_TRAP category");

        JsonNode first = arr.get(0);
        assertTrue("PZ-00004".equals(first.get("puzzleId").asText()), "Expected first puzzle PZ-00004");
        assertTrue(!first.get("difficulty").asText().isEmpty(), "difficulty must be non-empty");
        assertTrue(!first.get("objectiveTagline").asText().isEmpty(), "objectiveTagline must be non-empty");

        HttpResponse<String> filtered = sendGet(client, baseUrl + "/api/puzzles?category=ANTI_TRAP&limit=10");
        assertTrue(filtered.statusCode() == 200, "Expected 200 for filtered puzzles");
        JsonNode filteredArr = MAPPER.readTree(filtered.body());
        assertTrue(filteredArr.size() == 10, "Expected limit=10 filtered puzzles, got " + filteredArr.size());
        for (JsonNode item : filteredArr) {
            assertTrue("ANTI_TRAP".equals(item.get("category").asText()), "Filtered item must be ANTI_TRAP");
        }
        System.out.println("PASS Test 1: Loaded " + arr.size() + " puzzles across 4 categories.");
    }

    private static void testGetPuzzleDetailNoSolutionLeak(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 2: GET /api/puzzles/PZ-00004 (no solution leak) + 404 ---");
        HttpResponse<String> resp = sendGet(client, baseUrl + "/api/puzzles/PZ-00004");
        assertTrue(resp.statusCode() == 200, "Expected 200 for PZ-00004");
        String rawBody = resp.body();
        JsonNode detail = MAPPER.readTree(rawBody);

        assertTrue("PZ-00004".equals(detail.get("puzzleId").asText()), "puzzleId mismatch");
        assertTrue("HIDDEN_BINGO".equals(detail.get("category").asText()), "category mismatch");
        assertTrue(detail.get("board").size() == 15 && detail.get("board").get(0).size() == 15, "Expected 15x15 board");
        assertTrue(detail.get("playerRack").size() == 8, "Expected 8 rack tiles for PZ-00004");
        assertTrue(detail.get("tilesInBag").asInt() == 56, "Expected tilesInBag=56");
        assertTrue(detail.get("scores").get("player").asInt() == 229, "Expected myScore=229");
        assertTrue(detail.get("scores").get("bot").asInt() == 86, "Expected oppScore=86");
        assertTrue(!detail.get("objectiveText").asText().isEmpty(), "objectiveText must be present");
        assertTrue(detail.get("unseenCounts").size() >= 25, "unseenCounts must be present");

        // Ensure solution is NOT leaked prematurely
        assertTrue(!detail.has("solution"), "Detail response must not contain 'solution'");
        assertTrue(!detail.has("bestMoveTiles"), "Detail response must not contain 'bestMoveTiles'");
        assertTrue(!rawBody.contains("6x2=3x2x2"), "Detail body must not leak solution equation");

        HttpResponse<String> missing = sendGet(client, baseUrl + "/api/puzzles/PZ-DOES-NOT-EXIST");
        assertTrue(missing.statusCode() == 404, "Expected 404 for unknown puzzle, got " + missing.statusCode());
        System.out.println("PASS Test 2: Puzzle detail loaded cleanly without leaking solution.");
    }

    private static void testHintsLevel1AndLevel2(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 3: POST /api/puzzles/PZ-00004/hint (Level 1 & Level 2) ---");
        HttpResponse<String> r1 = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/hint", "{\"level\":1}");
        assertTrue(r1.statusCode() == 200, "Expected 200 for level 1 hint");
        JsonNode h1 = MAPPER.readTree(r1.body());
        assertTrue(h1.get("level").asInt() == 1, "Expected level=1");
        assertTrue(h1.get("anchorLine").asText().contains("13"), "Level 1 hint should mention Row 13");
        assertTrue(h1.get("tilesUsed").asInt() == 8, "Level 1 hint should report 8 tiles");
        assertTrue(h1.get("bestMoveTiles").isNull(), "Level 1 hint must not reveal bestMoveTiles");
        assertTrue(h1.get("bestMoveSummary").isNull(), "Level 1 hint must not reveal bestMoveSummary");

        HttpResponse<String> r2 = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/hint", "{\"level\":2}");
        assertTrue(r2.statusCode() == 200, "Expected 200 for level 2 hint");
        JsonNode h2 = MAPPER.readTree(r2.body());
        assertTrue(h2.get("level").asInt() == 2, "Expected level=2");
        assertTrue(h2.get("bestMoveScore").asInt() == 55, "Expected solution score 55");
        assertTrue(h2.get("bestMoveTiles").isArray() && h2.get("bestMoveTiles").size() == 8,
                "Level 2 hint must return 8 ghost tiles");
        assertTrue(!h2.get("bestMoveSummary").asText().isEmpty(), "Level 2 hint must return equation summary");
        System.out.println("PASS Test 3: Level 1 = '" + h1.get("hintText").asText()
                + "' | Level 2 = '" + h2.get("bestMoveSummary").asText() + "'");
    }

    private static void testInvalidAttemptReturns400(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 4: POST /api/puzzles/PZ-00004/attempt (invalid -> HTTP 400) ---");
        // Disconnected single tile at (0, 14) -> illegal placement
        String badBody = "{\"placements\":[{\"row\":0,\"col\":14,\"rackIndex\":0}]}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/attempt", badBody);
        assertTrue(resp.statusCode() == 400, "Expected HTTP 400 for disconnected placement, got " + resp.statusCode());
        JsonNode err = MAPPER.readTree(resp.body());
        assertTrue(!err.get("error").asText().isEmpty(), "Expected EN error text");
        assertTrue(!err.get("errorTh").asText().isEmpty(), "Expected TH error text");

        // Connected but invalid math equation: placing "3" right next to "6" at (13, 2) -> "63" (no '=')
        String badEqBody = "{\"placements\":[{\"row\":13,\"col\":2,\"rackIndex\":0}]}";
        HttpResponse<String> resp2 = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/attempt", badEqBody);
        assertTrue(resp2.statusCode() == 400, "Expected HTTP 400 for invalid equation, got " + resp2.statusCode());
        System.out.println("PASS Test 4: Disconnected placement & invalid equation both rejected with HTTP 400.");
    }

    private static void testMissedBingoReturnsNonSolvedNoLeak(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 5a: POST /api/puzzles/PZ-00004/attempt (valid short move -> non-SOLVED, no leak) ---");
        // Valid 4-tile equation on Row 13: 6 = 3 x 2 (misses the 8-tile Bingo!)
        String shortPayload = "{\"placements\":["
                + "{\"row\":13,\"col\":2,\"rackIndex\":2},"
                + "{\"row\":13,\"col\":3,\"rackIndex\":0},"
                + "{\"row\":13,\"col\":4,\"rackIndex\":4},"
                + "{\"row\":13,\"col\":5,\"rackIndex\":1}"
                + "]}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/attempt", shortPayload);
        assertTrue(resp.statusCode() == 200, "Expected HTTP 200 for legal short equation, got " + resp.statusCode() + " -> " + resp.body());

        JsonNode res = MAPPER.readTree(resp.body());
        assertTrue(!res.get("solved").asBoolean(), "Short 4-tile move must not solve HIDDEN_BINGO");
        String verdict = res.get("verdict").asText();
        assertTrue("WRONG".equals(verdict) || "CLOSE".equals(verdict), "Expected WRONG or CLOSE, got " + verdict);
        assertTrue(res.get("bestMoveTiles").isNull(), "Unsolved attempt must not leak bestMoveTiles");
        assertTrue(res.get("bestMoveSummary").isNull(), "Unsolved attempt must not leak bestMoveSummary");
        System.out.println("PASS Test 5a: Short move graded as " + verdict + " (+" + res.get("playerScore").asInt()
                + " pts) -> " + res.get("feedback").asText());
    }

    private static void testSolveHiddenBingoExact(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 5: POST /api/puzzles/PZ-00004/attempt (exact 8-tile BINGO -> SOLVED) ---");
        // PZ-00004 rack: 0:"3", 1:"2", 2:"=", 3:"x/÷", 4:"x", 5:"2", 6:"x/÷", 7:"2"
        // Solution on Row 13 (anchored to "6" at (13,1)): 6 x 2 = 3 x 2 x 2
        // (13,2)="x" [idx 4], (13,3)="2" [idx 1], (13,4)="=" [idx 2], (13,5)="3" [idx 0],
        // (13,6)="x/÷"->"x" [idx 3], (13,7)="2" [idx 5], (13,8)="x/÷"->"x" [idx 6], (13,9)="2" [idx 7]
        String solPayload = "{\"placements\":["
                + "{\"row\":13,\"col\":2,\"rackIndex\":4},"
                + "{\"row\":13,\"col\":3,\"rackIndex\":1},"
                + "{\"row\":13,\"col\":4,\"rackIndex\":2},"
                + "{\"row\":13,\"col\":5,\"rackIndex\":0},"
                + "{\"row\":13,\"col\":6,\"rackIndex\":3,\"blankSymbol\":\"x\"},"
                + "{\"row\":13,\"col\":7,\"rackIndex\":5},"
                + "{\"row\":13,\"col\":8,\"rackIndex\":6,\"blankSymbol\":\"x\"},"
                + "{\"row\":13,\"col\":9,\"rackIndex\":7}"
                + "]}";

        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/puzzles/PZ-00004/attempt", solPayload);
        assertTrue(resp.statusCode() == 200, "Expected HTTP 200 for valid solution, got " + resp.statusCode() + " -> " + resp.body());

        JsonNode res = MAPPER.readTree(resp.body());
        assertTrue("SOLVED".equals(res.get("verdict").asText()), "Expected SOLVED, got " + res);
        assertTrue(res.get("solved").asBoolean(), "Expected solved=true");
        assertTrue(res.get("playerScore").asInt() == 55, "Expected playerScore=55, got " + res.get("playerScore").asInt());
        assertTrue(res.get("tilesUsed").asInt() == 8, "Expected tilesUsed=8");
        assertTrue(res.get("bestMoveTiles").isArray() && res.get("bestMoveTiles").size() == 8,
                "Expected bestMoveTiles populated on SOLVED");
        System.out.println("PASS Test 5: PZ-00004 solved (" + res.get("playerEquation").asText()
                + " +" + res.get("playerScore").asInt() + " pts) -> " + res.get("feedback").asText());
    }

    private static void testAntiTrapDetectsTrapMove(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 6a: POST /api/puzzles/PZ-00013/attempt (greedy trap move -> TRAP) ---");
        // PZ-00013 rack: 0:"=", 1:"=", 2:"2", 3:"6", 4:"-", 5:"BLANK", 6:"BLANK", 7:"9"
        // Trap move on Col 0: 8 = 26 - 9 - 9 (uses both BLANKs, hits 3E at (14,0) for 40 pts, terrible equity -8.5!)
        String trapPayload = "{\"placements\":["
                + "{\"row\":8,\"col\":0,\"rackIndex\":0},"
                + "{\"row\":9,\"col\":0,\"rackIndex\":2},"
                + "{\"row\":10,\"col\":0,\"rackIndex\":3},"
                + "{\"row\":11,\"col\":0,\"rackIndex\":4},"
                + "{\"row\":12,\"col\":0,\"rackIndex\":7},"
                + "{\"row\":13,\"col\":0,\"rackIndex\":5,\"blankSymbol\":\"-\"},"
                + "{\"row\":14,\"col\":0,\"rackIndex\":6,\"blankSymbol\":\"9\"}"
                + "]}";
        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/puzzles/PZ-00013/attempt", trapPayload);
        assertTrue(resp.statusCode() == 200, "Expected HTTP 200 for legal trap move, got " + resp.statusCode() + " -> " + resp.body());

        JsonNode res = MAPPER.readTree(resp.body());
        assertTrue("TRAP".equals(res.get("verdict").asText()), "Expected TRAP verdict on greedy trap move, got " + res);
        assertTrue(!res.get("solved").asBoolean(), "Trap move must not be marked solved");
        assertTrue(res.get("playerScore").asInt() == 40, "Expected trap raw score 40, got " + res.get("playerScore").asInt());
        assertTrue(res.get("bestMoveTiles").isNull(), "TRAP verdict must not leak bestMoveTiles");
        System.out.println("PASS Test 6a: Greedy 40-pt double-blank trap detected -> " + res.get("feedback").asText());
    }

    private static void testSolveAntiTrapExact(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 6: POST /api/puzzles/PZ-00013/attempt (ANTI_TRAP exact -> SOLVED) ---");
        // PZ-00013 rack: 0:"=", 1:"=", 2:"2", 3:"6", 4:"-", 5:"BLANK", 6:"BLANK", 7:"9"
        // Solution on Col 0 (anchored to BLANK="8" at (7,0)): 8 - 2 = 6
        // (8,0)="-" [idx 4], (9,0)="2" [idx 2], (10,0)="=" [idx 0], (11,0)="6" [idx 3]
        String solPayload = "{\"placements\":["
                + "{\"row\":8,\"col\":0,\"rackIndex\":4},"
                + "{\"row\":9,\"col\":0,\"rackIndex\":2},"
                + "{\"row\":10,\"col\":0,\"rackIndex\":0},"
                + "{\"row\":11,\"col\":0,\"rackIndex\":3}"
                + "]}";

        HttpResponse<String> resp = sendPost(client, baseUrl + "/api/puzzles/PZ-00013/attempt", solPayload);
        assertTrue(resp.statusCode() == 200, "Expected HTTP 200 for PZ-00013 solution, got " + resp.statusCode() + " -> " + resp.body());

        JsonNode res = MAPPER.readTree(resp.body());
        assertTrue("SOLVED".equals(res.get("verdict").asText()), "Expected SOLVED on ANTI_TRAP, got " + res);
        assertTrue(res.get("playerScore").asInt() == 18, "Expected playerScore=18, got " + res.get("playerScore").asInt());
        System.out.println("PASS Test 6: ANTI_TRAP PZ-00013 solved (" + res.get("playerEquation").asText()
                + " +" + res.get("playerScore").asInt() + " pts) -> " + res.get("feedback").asText());
    }

    private static void testHardBingoCurationAndTags(HttpClient client, String baseUrl) throws Exception {
        System.out.println("\n--- Test 7: HARD_BINGO Virtual Category, 0-Blank Subset & hardTags Reveal ---");
        HttpResponse<String> countsResp = sendGet(client, baseUrl + "/api/puzzles/counts");
        assertTrue(countsResp.statusCode() == 200, "Expected 200 from /api/puzzles/counts");
        JsonNode counts = MAPPER.readTree(countsResp.body());
        int hiddenCount = counts.get("HIDDEN_BINGO").asInt();
        int hardCount = counts.get("HARD_BINGO").asInt();
        assertTrue(hardCount > 0 && hardCount < hiddenCount,
                "HARD_BINGO must be a non-empty strict subset of HIDDEN_BINGO (hard=" + hardCount + ", hidden=" + hiddenCount + ")");
        assertTrue(hardCount >= 350 && hardCount <= 750,
                "Expected HARD_BINGO count in elite 10-20% range (~350-750), got " + hardCount);

        HttpResponse<String> hbResp = sendGet(client, baseUrl + "/api/puzzles?category=HARD_BINGO");
        assertTrue(hbResp.statusCode() == 200, "Expected 200 from ?category=HARD_BINGO");
        JsonNode hbArr = MAPPER.readTree(hbResp.body());
        assertTrue(hbArr.size() == hardCount, "HARD_BINGO list size mismatch");
        for (JsonNode item : hbArr) {
            assertTrue("HIDDEN_BINGO".equals(item.get("category").asText()),
                    "Every HARD_BINGO puzzle must have underlying category HIDDEN_BINGO");
            assertTrue(item.get("isHardBingo").asBoolean(),
                    "Every HARD_BINGO puzzle must have isHardBingo=true");
            assertTrue(!item.has("hardTags"), "Summary list must not leak hardTags");
        }

        // Verify 0 blanks in rack and no spoiler hardTags on first 10 HARD_BINGO details
        int checkCount = Math.min(10, hbArr.size());
        for (int i = 0; i < checkCount; i++) {
            String pid = hbArr.get(i).get("puzzleId").asText();
            JsonNode detail = MAPPER.readTree(sendGet(client, baseUrl + "/api/puzzles/" + pid).body());
            assertTrue(detail.get("isHardBingo").asBoolean(), pid + " detail must report isHardBingo=true");
            assertTrue(!detail.has("hardTags"), pid + " detail must not leak hardTags prematurely");
            for (JsonNode tile : detail.get("playerRack")) {
                assertTrue(!tile.get("isBlank").asBoolean(),
                        "HARD_BINGO puzzle " + pid + " must have 0 BLANK tiles in rack!");
            }
        }

        // Verify PZ-00017 (HARD_BINGO) Level 1 hint hides hardTags, Level 2 reveals hardTags
        JsonNode h1 = MAPPER.readTree(sendPost(client, baseUrl + "/api/puzzles/PZ-00017/hint", "{\"level\":1}").body());
        assertTrue(h1.get("hardTags").isNull(), "Level 1 hint must not leak hardTags");
        JsonNode h2 = MAPPER.readTree(sendPost(client, baseUrl + "/api/puzzles/PZ-00017/hint", "{\"level\":2}").body());
        assertTrue(h2.get("hardTags").isArray() && h2.get("hardTags").size() >= 2,
                "Level 2 hint for HARD_BINGO must include hardTags");

        // Solve PZ-00017 exactly and verify hardTags returned on SOLVED
        String solPayload = "{\"placements\":["
                + "{\"row\":0,\"col\":5,\"rackIndex\":0},"
                + "{\"row\":1,\"col\":5,\"rackIndex\":2},"
                + "{\"row\":3,\"col\":5,\"rackIndex\":1},"
                + "{\"row\":4,\"col\":5,\"rackIndex\":4},"
                + "{\"row\":6,\"col\":5,\"rackIndex\":3},"
                + "{\"row\":8,\"col\":5,\"rackIndex\":7,\"blankSymbol\":\"+\"},"
                + "{\"row\":9,\"col\":5,\"rackIndex\":5},"
                + "{\"row\":10,\"col\":5,\"rackIndex\":6}"
                + "]}";
        HttpResponse<String> solveResp = sendPost(client, baseUrl + "/api/puzzles/PZ-00017/attempt", solPayload);
        assertTrue(solveResp.statusCode() == 200, "Expected 200 solving PZ-00017, got " + solveResp.statusCode());
        JsonNode solved = MAPPER.readTree(solveResp.body());
        assertTrue(solved.get("solved").asBoolean(), "Expected PZ-00017 SOLVED");
        assertTrue(solved.get("playerScore").asInt() == 64, "Expected PZ-00017 score=64");
        assertTrue(solved.get("hardTags").isArray() && solved.get("hardTags").size() >= 3,
                "Solved HARD_BINGO must return hardTags, got " + solved.get("hardTags"));
        assertTrue("No Blank".equals(solved.get("hardTags").get(0).asText()),
                "First hardTag should be 'No Blank'");

        System.out.printf("PASS Test 7: Curated %d HARD_BINGO puzzles (%.1f%% of %d HIDDEN_BINGO, 0 blanks) | PZ-00017 tags: %s%n",
                hardCount, 100.0 * hardCount / hiddenCount, hiddenCount, solved.get("hardTags"));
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
