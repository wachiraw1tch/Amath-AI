package com.wachirawit.amath.api;

import com.wachirawit.amath.ai.BotProfile;
import com.wachirawit.amath.api.ApiDtos.*;
import io.javalin.Javalin;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Lightweight embedded Javalin 6 REST API server exposing A-Math Studio's
 * 3-engine roster (Abacus 1.0, Orca 1.0, Taipan 2.0) and MoveCoach for the Web App.
 */
public class ApiServer {

    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_ALLOWED_ORIGINS = "http://localhost:5173,http://localhost:3000";

    private final GameSessionManager sessionManager;
    private final PuzzleService puzzleService;
    private final List<String> allowedOrigins;
    private Javalin app;

    public ApiServer() {
        this(new GameSessionManager(), new PuzzleService(), resolveAllowedOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    public ApiServer(GameSessionManager sessionManager) {
        this(sessionManager, new PuzzleService(), resolveAllowedOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    public ApiServer(GameSessionManager sessionManager, PuzzleService puzzleService) {
        this(sessionManager, puzzleService, resolveAllowedOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    public ApiServer(GameSessionManager sessionManager, PuzzleService puzzleService, List<String> allowedOrigins) {
        this.sessionManager = (sessionManager != null) ? sessionManager : new GameSessionManager();
        this.puzzleService = (puzzleService != null) ? puzzleService : new PuzzleService();
        this.allowedOrigins = (allowedOrigins != null && !allowedOrigins.isEmpty())
                ? Collections.unmodifiableList(new ArrayList<>(allowedOrigins))
                : resolveAllowedOrigins(null);
    }

    public Javalin start(int port) {
        this.app = createApp(this.sessionManager, this.puzzleService, this.allowedOrigins).start(port);
        return this.app;
    }

    public void stop() {
        if (this.app != null) {
            this.app.stop();
            this.app = null;
        }
        this.sessionManager.shutdown();
    }

    public int getPort() {
        return (this.app != null) ? this.app.port() : -1;
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public GameSessionManager getSessionManager() {
        return sessionManager;
    }

    public PuzzleService getPuzzleService() {
        return puzzleService;
    }

    public static List<String> resolveAllowedOrigins(String rawOrigins) {
        String source = (rawOrigins == null || rawOrigins.isBlank()) ? DEFAULT_ALLOWED_ORIGINS : rawOrigins;
        List<String> origins = new ArrayList<>();
        for (String part : source.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                origins.add(trimmed);
            }
        }
        if (origins.isEmpty()) {
            return Arrays.asList("http://localhost:5173", "http://localhost:3000");
        }
        return Collections.unmodifiableList(origins);
    }

    public static Javalin createApp(GameSessionManager manager) {
        return createApp(manager, new PuzzleService(), resolveAllowedOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    public static Javalin createApp(GameSessionManager manager, PuzzleService puzzles) {
        return createApp(manager, puzzles, resolveAllowedOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    public static Javalin createApp(GameSessionManager manager, PuzzleService puzzles, List<String> allowedOrigins) {
        List<String> effectiveOrigins = (allowedOrigins != null && !allowedOrigins.isEmpty())
                ? allowedOrigins
                : resolveAllowedOrigins(null);

        Javalin app = Javalin.create(config -> {
            config.showJavalinBanner = false;
            config.bundledPlugins.enableCors(cors -> cors.addRule(rule -> {
                if (effectiveOrigins.contains("*")) {
                    rule.anyHost();
                } else {
                    String first = effectiveOrigins.get(0);
                    String[] rest = effectiveOrigins.subList(1, effectiveOrigins.size()).toArray(new String[0]);
                    rule.allowHost(first, rest);
                    rule.allowCredentials = true;
                }
            }));
        });

        // Exception handlers -> clean bilingual JSON responses
        app.exception(GameSessionManager.SessionNotFoundException.class, (e, ctx) -> {
            ctx.status(404).json(new ErrorResponse(e.getMessage(), e.messageTh));
        });
        app.exception(PuzzleService.PuzzleNotFoundException.class, (e, ctx) -> {
            ctx.status(404).json(new ErrorResponse(e.getMessage(), e.messageTh));
        });
        app.exception(GameSessionManager.InvalidMoveException.class, (e, ctx) -> {
            ctx.status(400).json(new ErrorResponse(e.getMessage(), e.messageTh));
        });
        app.exception(BadRequestResponse.class, (e, ctx) -> {
            ctx.status(400).json(new ErrorResponse(
                    "Invalid request payload: " + e.getMessage(),
                    "รูปแบบข้อมูลคำขอ (JSON) ไม่ถูกต้อง"
            ));
        });
        app.exception(IllegalArgumentException.class, (e, ctx) -> {
            ctx.status(400).json(new ErrorResponse(e.getMessage(), "พารามิเตอร์ไม่ถูกต้อง: " + e.getMessage()));
        });

        // 1. Health Check
        app.get("/api/health", ctx -> ctx.json(new HealthResponse(
                "ok",
                Arrays.asList(
                        BotProfile.ABACUS.getDisplayName(),
                        BotProfile.ORCA.getDisplayName(),
                        BotProfile.TAIPAN.getDisplayName()
                )
        )));

        // 2. Bot Roster Metadata for Web Start Screen Cards
        app.get("/api/bots", ctx -> ctx.json(buildBotCatalog()));

        // 3. Create New Game Session
        app.post("/api/games", ctx -> {
            CreateGameRequest req = parseOptionalBody(ctx, CreateGameRequest.class);
            GameStateResponse state = manager.createGame(req);
            ctx.status(201).json(state);
        });

        // 4. Fetch Current Game State
        app.get("/api/games/{id}", ctx -> {
            String gameId = ctx.pathParam("id");
            ctx.json(manager.getGameState(gameId));
        });

        // 5. Submit Player Equation Play
        app.post("/api/games/{id}/play", ctx -> {
            String gameId = ctx.pathParam("id");
            PlayMoveRequest req = ctx.bodyAsClass(PlayMoveRequest.class);
            ctx.json(manager.playMove(gameId, req));
        });

        // 6. Exchange Player Tiles
        app.post("/api/games/{id}/exchange", ctx -> {
            String gameId = ctx.pathParam("id");
            ExchangeRequest req = ctx.bodyAsClass(ExchangeRequest.class);
            ctx.json(manager.exchangeTiles(gameId, req));
        });

        // 7. Pass Turn
        app.post("/api/games/{id}/pass", ctx -> {
            String gameId = ctx.pathParam("id");
            ctx.json(manager.passTurn(gameId));
        });

        // 8. List Puzzles (supports optional ?category=&search=&offset=&limit=, including HARD_BINGO)
        app.get("/api/puzzles", ctx -> {
            String category = ctx.queryParam("category");
            String search = ctx.queryParam("search");
            Integer offset = parseOptionalInt(ctx.queryParam("offset"));
            Integer limit = parseOptionalInt(ctx.queryParam("limit"));
            ctx.json(puzzles.listPuzzles(category, search, offset, limit));
        });

        // 8b. Puzzle Category Counts Summary (including HARD_BINGO)
        app.get("/api/puzzles/counts", ctx -> ctx.json(puzzles.getCategoryCounts()));

        // 9. Get Playable Puzzle State (no solution leaked)
        app.get("/api/puzzles/{id}", ctx -> {
            String puzzleId = ctx.pathParam("id");
            ctx.json(puzzles.getPuzzle(puzzleId));
        });

        // 10. Submit Puzzle Attempt
        app.post("/api/puzzles/{id}/attempt", ctx -> {
            String puzzleId = ctx.pathParam("id");
            PlayMoveRequest req = ctx.bodyAsClass(PlayMoveRequest.class);
            ctx.json(puzzles.evaluateAttempt(puzzleId, req));
        });

        // 11. Request Puzzle Hint (Level 1 = tactical hint, Level 2 = solution reveal)
        app.post("/api/puzzles/{id}/hint", ctx -> {
            String puzzleId = ctx.pathParam("id");
            PuzzleHintRequest req = parseOptionalBody(ctx, PuzzleHintRequest.class);
            ctx.json(puzzles.getHint(puzzleId, req));
        });

        return app;
    }

    private static Integer parseOptionalInt(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return Integer.parseInt(raw.trim());
    }

    private static <T> T parseOptionalBody(Context ctx, Class<T> clazz) {
        String body = ctx.body();
        if (body == null || body.isBlank()) {
            return null;
        }
        return ctx.bodyAsClass(clazz);
    }

    private static List<BotCatalogItem> buildBotCatalog() {
        return Arrays.asList(
                new BotCatalogItem(
                        BotProfile.ABACUS.name(),
                        BotProfile.ABACUS.getDisplayName(),
                        BotProfile.ABACUS.getBadge(),
                        "Fast classic heuristic sparring partner",
                        BotProfile.ABACUS.getDescription(),
                        BotProfile.ABACUS.getAccentHex(),
                        BotProfile.ABACUS.getSoftTintHex(),
                        "Intermediate"
                ),
                new BotCatalogItem(
                        BotProfile.ORCA.name(),
                        BotProfile.ORCA.getDisplayName(),
                        BotProfile.ORCA.getBadge(),
                        "Lockdown & multiplier denial specialist",
                        BotProfile.ORCA.getDescription(),
                        BotProfile.ORCA.getAccentHex(),
                        BotProfile.ORCA.getSoftTintHex(),
                        "Master"
                ),
                new BotCatalogItem(
                        BotProfile.TAIPAN.name(),
                        BotProfile.TAIPAN.getDisplayName(),
                        BotProfile.TAIPAN.getBadge(),
                        "Balanced pro engine with 2-ply CRN sim",
                        BotProfile.TAIPAN.getDescription(),
                        BotProfile.TAIPAN.getAccentHex(),
                        BotProfile.TAIPAN.getSoftTintHex(),
                        "Grandmaster"
                )
        );
    }

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isBlank()) {
            port = Integer.parseInt(envPort.trim());
        } else if (args.length >= 1) {
            port = Integer.parseInt(args[0].trim());
        }

        ApiServer server = new ApiServer();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "amath-api-shutdown"));
        server.start(port);
        System.out.println("=================================================================");
        System.out.println("  A-Math Studio REST API Server running on http://localhost:" + server.getPort());
        System.out.println("  Engines : Abacus 1.0 | Orca 1.0 | Taipan 2.0");
        System.out.println("  CORS    : " + String.join(", ", server.getAllowedOrigins()));
        System.out.println("  Routes  : GET  /api/health");
        System.out.println("            GET  /api/bots");
        System.out.println("            POST /api/games");
        System.out.println("            GET  /api/games/{id}");
        System.out.println("            POST /api/games/{id}/play");
        System.out.println("            POST /api/games/{id}/exchange");
        System.out.println("            POST /api/games/{id}/pass");
        System.out.println("            GET  /api/puzzles (" + server.getPuzzleService().getPuzzleCount()
                + " loaded, " + server.getPuzzleService().getHardBingoCount() + " HARD_BINGO)");
        System.out.println("            GET  /api/puzzles/counts");
        System.out.println("            GET  /api/puzzles/{id}");
        System.out.println("            POST /api/puzzles/{id}/attempt");
        System.out.println("            POST /api/puzzles/{id}/hint");
        System.out.println("=================================================================");
    }
}
