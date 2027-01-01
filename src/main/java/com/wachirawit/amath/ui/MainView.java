package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BotProfile;
import com.wachirawit.amath.ai.MoveCoach;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Stage;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;


public class MainView extends Application {

    private static final double CELL_SIZE = 35.0;
    private static final double EVAL_BAR_HEIGHT = 530.0;
    private static final double GRAPH_PAD_L = 28.0;
    private static final double GRAPH_PAD_R = 14.0;
    private static final double GRAPH_PAD_T = 10.0;
    private static final double GRAPH_PAD_B = 20.0;

    // Palette: a tournament table with a green board and ivory tiles
    private static final String TABLE = "#DDE1D9";
    private static final String PANEL = "#F7F8F4";
    private static final String INK = "#18211C";
    private static final String MUTED = "#576159";
    private static final String RULE = "#C9CFC5";
    private static final String BOARD = "#1F4D3A";
    private static final String SQUARE = "#3A6B54";
    private static final String TILE_FACE = "#FBF5E1";
    private static final String TILE_EDGE = "#B7A77C";
    private static final String PLAYER = "#1F4FB2";
    private static final String BOT = "#B03A22";
    private static final String TRIPLE_EQ = "#C0392B";
    private static final String DOUBLE_EQ = "#EDC14A";
    private static final String TRIPLE_PC = "#2C6AA8";
    private static final String DOUBLE_PC = "#EE9552";

    // The first installed family wins, so the app looks right on Windows, macOS, and Linux
    private static final String UI_FONT = pickFont("Segoe UI", "Helvetica Neue", "Noto Sans");
    private static final String NUM_FONT = pickFont("Franklin Gothic Medium", "Avenir Next", "Libre Franklin", "Segoe UI");
    private static final String MONO_FONT = pickFont("Cascadia Mono", "Consolas", "SF Mono", "DejaVu Sans Mono", UI_FONT);

    private enum ButtonKind { PRIMARY, SECONDARY, SELECTED }

    private static String pickFont(String... candidates) {
        List<String> installed = Font.getFamilies();
        for (String family : candidates) {
            if (installed.contains(family)) return family;
        }
        return Font.getDefault().getFamily();
    }
    private Stage primaryStage;
    private VBox leftPanelContainer;
    private GameController controller;
    private BorderPane root;
    private GridPane gridPane;
    private HBox rackBox;
    private VBox evalBarContainer;
    private VBox bottomDock;
    private VBox rightPanelContainer;

    private Integer selectedRackIndex = null;
    private Integer selectedBoardRow = null;
    private Integer selectedBoardCol = null;

    private boolean isSwapping = false;
    private final List<Integer> selectedTilesToSwap = new ArrayList<>();

    private boolean isCoachAnalyzing = false;
    private boolean isBotThinking = false;
    private boolean showBestMoveOverlay = false;
    private BotProfile selectedBotProfile = BotProfile.TAIPAN;
    private GameController.FirstMover selectedFirstMover = GameController.FirstMover.YOU;
    private final AtomicInteger sessionCounter = new AtomicInteger(0);

    private String botAccent() {
        return (controller != null && controller.getBotProfile() != null)
                ? controller.getBotProfile().getAccentHex()
                : BOT;
    }

    private String botTint() {
        return (controller != null && controller.getBotProfile() != null)
                ? controller.getBotProfile().getSoftTintHex()
                : "#FFD9CC";
    }

    @Override
    public void start(Stage primaryStage) {
        this.primaryStage = primaryStage;
        controller = new GameController(selectedBotProfile, selectedFirstMover, true);

        root = new BorderPane();
        root.setStyle("-fx-background-color: " + TABLE + ";");

        // Center workspace: win chance bar, board, rack, and actions
        evalBarContainer = new VBox(6);
        evalBarContainer.setAlignment(Pos.CENTER);
        evalBarContainer.setMinWidth(36);
        evalBarContainer.setPrefWidth(36);

        gridPane = new GridPane();
        gridPane.setHgap(2);
        gridPane.setVgap(2);
        gridPane.setAlignment(Pos.CENTER);

        VBox boardFrame = new VBox(8, gridPane, createBoardLegend());
        boardFrame.setPadding(new Insets(8, 12, 9, 8));
        boardFrame.setAlignment(Pos.CENTER);
        boardFrame.setStyle("-fx-background-color: " + BOARD + "; -fx-background-radius: 6;");

        HBox boardAndEval = new HBox(10, evalBarContainer, boardFrame);
        boardAndEval.setAlignment(Pos.CENTER);

        bottomDock = new VBox(10);
        bottomDock.setAlignment(Pos.CENTER);

        VBox centerWorkspace = new VBox(12, boardAndEval, bottomDock);
        centerWorkspace.setAlignment(Pos.CENTER);
        centerWorkspace.setPadding(new Insets(10, 12, 10, 12));

        ScrollPane centerScroll = new ScrollPane(centerWorkspace);
        centerScroll.setFitToWidth(true);
        centerScroll.setFitToHeight(true);
        centerScroll.setStyle("-fx-background: " + TABLE + "; -fx-background-color: " + TABLE + "; -fx-padding: 0;");

        rightPanelContainer = new VBox();
        rightPanelContainer.setPrefWidth(340);
        rightPanelContainer.setStyle("-fx-background-color: " + PANEL + "; -fx-border-color: " + RULE + "; -fx-border-width: 0 0 0 1;");

        leftPanelContainer = new VBox();
        leftPanelContainer.setPrefWidth(268);
        leftPanelContainer.setStyle("-fx-background-color: " + PANEL + "; -fx-border-color: " + RULE + "; -fx-border-width: 0 1 0 0;");

        root.setLeft(leftPanelContainer);
        root.setCenter(centerScroll);
        root.setRight(rightPanelContainer);

        refreshUI();

        Scene scene = new Scene(root, 1280, 820);
        primaryStage.setTitle("A-Math Studio");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private HBox createBoardLegend() {
        HBox legend = new HBox(14,
                createLegendItem(TRIPLE_EQ, "3E  equation ×3"),
                createLegendItem(DOUBLE_EQ, "2E  equation ×2"),
                createLegendItem(TRIPLE_PC, "3P  tile ×3"),
                createLegendItem(DOUBLE_PC, "2P  tile ×2"));
        legend.setAlignment(Pos.CENTER);
        return legend;
    }

    private HBox createLegendItem(String colorHex, String text) {
        Region swatch = new Region();
        swatch.setMinSize(10, 10);
        swatch.setMaxSize(10, 10);
        swatch.setStyle("-fx-background-color: " + colorHex + ";");
        HBox item = new HBox(5, swatch, createText(text, 11, FontWeight.NORMAL, "#E4EDE6"));
        item.setAlignment(Pos.CENTER_LEFT);
        return item;
    }

    private void openNewGameDialog() {
        Optional<NewGameDialog.MatchConfig> cfg = NewGameDialog.showAndWait(
                primaryStage,
                selectedBotProfile,
                selectedFirstMover,
                controller.isCoachEnabled(),
                UI_FONT,
                NUM_FONT
        );
        cfg.ifPresent(c -> startNewGame(c.botProfile, c.firstMover, c.coachEnabled));
    }

    private void startNewGame() {
        startNewGame(selectedBotProfile, selectedFirstMover, controller.isCoachEnabled());
    }

    private void startNewGame(BotProfile profile, GameController.FirstMover firstMover, boolean coachEnabled) {
        final int mySession = sessionCounter.incrementAndGet();
        selectedBotProfile = (profile != null) ? profile : BotProfile.TAIPAN;
        selectedFirstMover = (firstMover != null) ? firstMover : GameController.FirstMover.YOU;

        controller = new GameController(selectedBotProfile, selectedFirstMover, coachEnabled);

        isSwapping = false;
        isCoachAnalyzing = false;
        isBotThinking = !controller.isPlayerTurn();
        showBestMoveOverlay = false;
        selectedTilesToSwap.clear();
        clearSelection();
        refreshUI();

        if (!controller.isPlayerTurn() && !controller.isGameOver()) {
            triggerBotOpeningMove(mySession);
        }
    }

    private void triggerBotOpeningMove(int mySession) {
        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(200);
                if (sessionCounter.get() != mySession) return;
                controller.executeBotTurn();
                Platform.runLater(() -> {
                    if (sessionCounter.get() != mySession) return;
                    isBotThinking = false;
                    refreshUI();
                    if (controller.isGameOver()) {
                        showGameOverDialog();
                    }
                });
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "amath-ai-worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void refreshUI() {
        root.setTop(createTopHeader());
        refreshTileTrackerUI();
        refreshEvalBarUI();
        refreshBoardUI();
        refreshBottomDockUI();
        refreshRightPanelUI();
        
    }

    // =========================================================================
    // TOP HEADER BAR
    // =========================================================================
    private HBox createTopHeader() {
        HBox header = new HBox(10);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(9, 16, 9, 16));
        header.setStyle("-fx-background-color: " + PANEL + "; -fx-border-color: " + INK + "; -fx-border-width: 0 0 2 0;");

        Label lblLogo = new Label("A-Math Studio");
        lblLogo.setFont(Font.font(NUM_FONT, FontWeight.BOLD, 21));
        lblLogo.setTextFill(Color.valueOf(INK));
        HBox.setMargin(lblLogo, new Insets(0, 14, 0, 0));

        String botName = controller.getBot().getName();
        String statusText;
        if (controller.isGameOver()) statusText = "Game over";
        else if (isBotThinking) statusText = botName + " is thinking...";
        else if (isSwapping) statusText = "Exchanging tiles";
        else statusText = "Your turn";
        Label lblStatus = createText(statusText, 13, FontWeight.BOLD,
                isBotThinking ? botAccent() : (controller.isGameOver() ? INK : PLAYER));
        lblStatus.setMinWidth(135);

        Label lblBag = createText("Tiles in bag: " + controller.getRemainingTilesCount(), 13, FontWeight.NORMAL, MUTED);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label lblOpponent = createText("Opponent", 12, FontWeight.BOLD, MUTED);
        ComboBox<BotProfile> cmbBotSelector = new ComboBox<>();
        cmbBotSelector.getItems().addAll(BotProfile.ABACUS, BotProfile.ORCA, BotProfile.TAIPAN);
        cmbBotSelector.setValue(selectedBotProfile);
        cmbBotSelector.setCursor(Cursor.HAND);
        cmbBotSelector.setStyle(
                "-fx-background-color: " + PANEL + "; -fx-border-color: #8E968C; " +
                "-fx-border-radius: 3; -fx-background-radius: 3; " +
                "-fx-font-family: '" + UI_FONT + "'; -fx-font-size: 12px; -fx-font-weight: bold;"
        );
        cmbBotSelector.setOnAction(e -> {
            BotProfile chosen = cmbBotSelector.getValue();
            if (chosen != null && chosen != selectedBotProfile) {
                selectedBotProfile = chosen;
                startNewGame();
            }
        });

        boolean coachOn = controller.isCoachEnabled();
        Button btnCoachToggle = createButton(coachOn ? "Coach on" : "Coach off",
                coachOn ? ButtonKind.SELECTED : ButtonKind.SECONDARY);
        btnCoachToggle.setOnAction(e -> {
            controller.setCoachEnabled(!controller.isCoachEnabled());
            if (!controller.isCoachEnabled()) showBestMoveOverlay = false;
            refreshUI();
        });

        Button btnNewGame = createButton("New game", ButtonKind.SECONDARY);
        btnNewGame.setOnAction(e -> openNewGameDialog());

        Button btnExit = createButton("Exit", ButtonKind.SECONDARY);
        btnExit.setOnAction(e -> Platform.exit());

        header.getChildren().addAll(lblLogo, lblStatus, lblBag, spacer, lblOpponent, cmbBotSelector, btnCoachToggle, btnNewGame, btnExit);
        return header;
    }

    // =========================================================================
    // VERTICAL WIN CHANCE BAR
    // =========================================================================
    private void refreshEvalBarUI() {
        evalBarContainer.getChildren().clear();

        double pWin = Math.max(0.02, Math.min(0.98, controller.getPlayerWinProb()));
        if (controller.isGameOver()) {
            pWin = controller.getPlayerWinProb();
        }
        int playerPct = (int) Math.round(controller.getPlayerWinProb() * 100.0);
        int botPct = 100 - playerPct;

        Label lblBotPct = createText(botPct + "%", 12, FontWeight.BOLD, botAccent());

        double playerHeight = EVAL_BAR_HEIGHT * pWin;
        double botHeight = EVAL_BAR_HEIGHT - playerHeight;

        Region botFill = createBarFill(botHeight, botAccent());
        Region playerFill = createBarFill(playerHeight, PLAYER);

        Region midLine = new Region();
        midLine.setPrefSize(22, 2);
        midLine.setMaxSize(22, 2);
        midLine.setStyle("-fx-background-color: #FFFFFF;");

        VBox barTrack = new VBox(botFill, playerFill);
        barTrack.setPrefSize(14, EVAL_BAR_HEIGHT);
        barTrack.setMaxSize(14, EVAL_BAR_HEIGHT);

        StackPane barStack = new StackPane(barTrack, midLine);
        barStack.setAlignment(Pos.CENTER);

        Label lblPlayerPct = createText(playerPct + "%", 12, FontWeight.BOLD, PLAYER);

        lblBotPct.setMinWidth(Region.USE_PREF_SIZE);
        lblPlayerPct.setMinWidth(Region.USE_PREF_SIZE);

        evalBarContainer.getChildren().addAll(lblBotPct, barStack, lblPlayerPct);
    }

    private Region createBarFill(double height, String colorHex) {
        Region fill = new Region();
        fill.setPrefWidth(14);
        fill.setMinHeight(height);
        fill.setPrefHeight(height);
        fill.setMaxHeight(height);
        fill.setStyle("-fx-background-color: " + colorHex + ";");
        return fill;
    }

    // =========================================================================
    // 15x15 BOARD + COORDINATES + AI BEST MOVE GHOST OVERLAY
    // =========================================================================
    private void refreshBoardUI() {
        gridPane.getChildren().clear();

        // Map ghost positions when the player is viewing the AI move
        Map<String, MoveCoach.MoveGhost> ghostMap = new HashMap<>();
        if (showBestMoveOverlay && controller.getLastCoachReport() != null) {
            for (MoveCoach.MoveGhost g : controller.getLastCoachReport().bestMoveGhosts) {
                ghostMap.put(g.row + "," + g.col, g);
            }
        }

        // Column numbers 0-14
        for (int c = 0; c < 15; c++) {
            Label colLbl = new Label(String.valueOf(c));
            colLbl.setFont(Font.font(UI_FONT, FontWeight.NORMAL, 10));
            colLbl.setTextFill(Color.valueOf("#B9CCBF"));
            colLbl.setPrefWidth(CELL_SIZE);
            colLbl.setAlignment(Pos.CENTER);
            gridPane.add(colLbl, c + 1, 0);
        }

        for (int r = 0; r < 15; r++) {
            // Row numbers 0-14
            Label rowLbl = new Label(String.valueOf(r));
            rowLbl.setFont(Font.font(UI_FONT, FontWeight.NORMAL, 10));
            rowLbl.setTextFill(Color.valueOf("#B9CCBF"));
            rowLbl.setPrefWidth(18);
            rowLbl.setAlignment(Pos.CENTER_RIGHT);
            gridPane.add(rowLbl, 0, r + 1);

            for (int c = 0; c < 15; c++) {
                final int row = r;
                final int col = c;
                CellType type = controller.getBoard().getCellType(r, c);
                Tile tile = controller.getBoard().getTileAt(r, c);

                boolean isPlacedThisTurn = controller.isTilePlacedThisTurn(row, col);
                boolean isLastBotTile = controller.isLastBotPlacement(row, col);
                boolean isSelectedOnBoard = (selectedBoardRow != null && selectedBoardRow == row
                        && selectedBoardCol != null && selectedBoardCol == col);
                MoveCoach.MoveGhost ghost = ghostMap.get(row + "," + col);

                StackPane cell = createCellUI(type, tile, false, isPlacedThisTurn, isSelectedOnBoard, isLastBotTile, ghost);

                cell.setOnMouseClicked(e -> {
                    if (!canInteract()) return;
                    if (isSwapping) return;

                    if (selectedRackIndex != null) {
                        controller.placeTileFromRack(row, col, selectedRackIndex);
                        clearSelection();
                    } else if (tile == null) {
                        if (selectedBoardRow != null && selectedBoardCol != null) {
                            controller.movePlacedTile(selectedBoardRow, selectedBoardCol, row, col);
                            clearSelection();
                        }
                    } else if (isPlacedThisTurn) {
                        if (isSelectedOnBoard) {
                            clearSelection();
                        } else {
                            selectedBoardRow = row;
                            selectedBoardCol = col;
                            selectedRackIndex = null;
                        }
                    }
                    refreshUI();
                });

                cell.setOnDragOver(e -> {
                    if (canInteract() && !isSwapping && tile == null
                            && e.getDragboard().hasString()
                            && e.getDragboard().getString().startsWith("RACK:")) {
                        e.acceptTransferModes(TransferMode.MOVE);
                    }
                    e.consume();
                });

                cell.setOnDragDropped(e -> {
                    Dragboard db = e.getDragboard();
                    if (canInteract() && !isSwapping && db.hasString() && db.getString().startsWith("RACK:")) {
                        int rackIdx = Integer.parseInt(db.getString().split(":")[1]);
                        controller.placeTileFromRack(row, col, rackIdx);
                        clearSelection();
                        refreshUI();
                        e.setDropCompleted(true);
                    }
                    e.consume();
                });

                gridPane.add(cell, c + 1, r + 1);
            }
        }
    }

    // =========================================================================
    // BOTTOM DOCK: RACK + ERGONOMIC ACTION BAR
    // =========================================================================
    private void refreshBottomDockUI() {
        bottomDock.getChildren().clear();

        if (isSwapping) {
            Label lblSwapHint = createText(String.format("Select the tiles to exchange (%d selected, up to %d)",
                    selectedTilesToSwap.size(), controller.getMaxSwappableTiles()), 13, FontWeight.BOLD, INK);
            bottomDock.getChildren().add(lblSwapHint);
        }

        rackBox = new HBox(6);
        rackBox.setAlignment(Pos.CENTER);
        rackBox.setPadding(new Insets(9, 16, 11, 16));
        rackBox.setMinHeight(64);
        rackBox.setMaxWidth(430);
        rackBox.setStyle(tileStyle(isSwapping ? "#8A6A12" : "#7A5C3E", "#513B26", 6));

        rackBox.setOnMouseClicked(e -> {
            if (canInteract() && !isSwapping && selectedBoardRow != null && selectedBoardCol != null) {
                controller.pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                clearSelection();
                refreshUI();
            }
        });

        List<Tile> rack = controller.getPlayer().getRack();
        for (int i = 0; i < rack.size(); i++) {
            final int index = i;
            Tile tile = rack.get(i);
            boolean isSelected = (selectedRackIndex != null && selectedRackIndex == index);

            StackPane tileUI = createCellUI(CellType.NORMAL, tile, isSelected, false, false, false, null);
            tileUI.setPrefSize(42, 42);

            tileUI.setOnMouseClicked(e -> {
                if (!canInteract()) return;

                if (!isSwapping) {
                    if (selectedBoardRow != null && selectedBoardCol != null) {
                        controller.pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                        clearSelection();
                    } else if (selectedRackIndex != null) {
                        if (selectedRackIndex == index) clearSelection();
                        else {
                            controller.insertTileInRack(selectedRackIndex, index);
                            clearSelection();
                        }
                    } else {
                        selectedRackIndex = index;
                        selectedBoardRow = null;
                    }
                } else {
                    if (selectedTilesToSwap.contains(index)) selectedTilesToSwap.remove(Integer.valueOf(index));
                    else selectedTilesToSwap.add(index);
                }
                refreshUI();
                e.consume();
            });

            if (isSwapping && selectedTilesToSwap.contains(index)) {
                tileUI.setStyle(tileStyle("#FFE27A", "#9A7400", 4));
                tileUI.setTranslateY(-7);
            }

            tileUI.setOnDragDetected(e -> {
                if (!canInteract() || isSwapping) return;
                clearSelection();
                Dragboard db = tileUI.startDragAndDrop(TransferMode.MOVE);
                ClipboardContent content = new ClipboardContent();
                content.putString("RACK:" + index);
                db.setContent(content);
                e.consume();
            });

            tileUI.setOnDragOver(e -> {
                if (canInteract() && !isSwapping && e.getDragboard().hasString()
                        && e.getDragboard().getString().startsWith("RACK:")) {
                    e.acceptTransferModes(TransferMode.MOVE);
                }
                e.consume();
            });

            tileUI.setOnDragDropped(e -> {
                Dragboard db = e.getDragboard();
                if (canInteract() && !isSwapping && db.hasString() && db.getString().startsWith("RACK:")) {
                    int fromIdx = Integer.parseInt(db.getString().split(":")[1]);
                    controller.insertTileInRack(fromIdx, index);
                    clearSelection();
                    refreshUI();
                    e.setDropCompleted(true);
                }
                e.consume();
            });

            if (canInteract() && !isSwapping) {
                tileUI.setCursor(Cursor.HAND);
                tileUI.setOnMouseEntered(e -> tileUI.setTranslateY(-5));
                tileUI.setOnMouseExited(e -> tileUI.setTranslateY(0));
            }
            rackBox.getChildren().add(tileUI);
        }

        // Action buttons under the rack
        HBox actionBar = new HBox(8);
        actionBar.setAlignment(Pos.CENTER);

        Button btnSubmit = createButton("Play equation", ButtonKind.PRIMARY);
        Button btnSwap = createButton(
                isSwapping ? (selectedTilesToSwap.isEmpty() ? "Cancel exchange" : "Confirm exchange") : "Exchange",
                isSwapping ? ButtonKind.SELECTED : ButtonKind.SECONDARY
        );
        Button btnShuffle = createButton("Shuffle", ButtonKind.SECONDARY);
        Button btnRecall = createButton("Recall tiles", ButtonKind.SECONDARY);
        Button btnPass = createButton("Pass turn", ButtonKind.SECONDARY);
        btnSubmit.setOnAction(e -> handleSubmitAction());
        btnSwap.setOnAction(e -> handleSwapAction());
        btnShuffle.setOnAction(e -> {
            controller.shufflePlayerRack();
            clearSelection();
            refreshBottomDockUI();
        });
        btnRecall.setOnAction(e -> {
            controller.recallAllTiles();
            clearSelection();
            refreshUI();
        });
        btnPass.setOnAction(e -> {
            controller.passTurn();
            clearSelection();
            onPlayerTurnCompleted();
        });

        boolean locked = !canInteract();
        if (locked || isSwapping) {
            btnSubmit.setDisable(true);
            btnShuffle.setDisable(true);
            btnRecall.setDisable(true);
            btnPass.setDisable(true);
            if (locked) btnSwap.setDisable(true);
        }

        actionBar.getChildren().addAll(btnSubmit, btnSwap, btnShuffle, btnRecall, btnPass);
        bottomDock.getChildren().addAll(rackBox, actionBar);
    }

    // =========================================================================
    // RIGHT PANEL: SCORE SHEET + WIN CHANCE + COACH + MOVE HISTORY
    // =========================================================================
    private void refreshRightPanelUI() {
        rightPanelContainer.getChildren().clear();

        VBox content = new VBox(12);
        content.setPadding(new Insets(16));

        // 1. Score
        String botName = controller.getBot().getName();
        String botColor = botAccent();
        int diff = controller.getPlayer().getScore() - controller.getBot().getScore();
        String diffText = (diff == 0) ? "Scores are level"
                : (diff > 0 ? "You lead by " + diff : botName + " leads by " + (-diff));

        VBox pBox = createScoreColumn("You", null, controller.getPlayer().getScore(),
                controller.isPlayerTurn() && !controller.isGameOver(), PLAYER);
        VBox bBox = createScoreColumn(botName, controller.getBotProfile().getBadge(), controller.getBot().getScore(),
                !controller.isPlayerTurn() && !controller.isGameOver(), botColor);
        pBox.setPrefWidth(150);
        bBox.setPrefWidth(150);
        HBox.setHgrow(pBox, Priority.ALWAYS);
        HBox.setHgrow(bBox, Priority.ALWAYS);
        HBox scores = new HBox(8, pBox, bBox);

        Label lblDiff = createText(diffText, 13, FontWeight.BOLD, INK);
        Label lblLastBot = createWrappedText(controller.getLastBotSummary(), MUTED);
        HBox telemetryStrip = createEngineTelemetryStrip(botColor);
        VBox scoreSection = new VBox(6, scores, lblDiff, lblLastBot, telemetryStrip);

        // 2. Move history
        VBox logLines = new VBox();
        List<String> history = controller.getMoveHistory();
        if (history.isEmpty()) {
            logLines.getChildren().add(createWrappedText("No moves yet. Your first move will appear here.", MUTED));
        } else {
            for (String line : history) {
                Label l = createText(line, 12, FontWeight.NORMAL, INK);
                l.setMaxWidth(Double.MAX_VALUE);
                l.setPadding(new Insets(4, 0, 4, 8));
                l.setStyle("-fx-border-color: transparent transparent " + RULE + " " +
                        (line.contains("You:") ? PLAYER : botColor) + "; -fx-border-width: 0 0 1 3;");
                logLines.getChildren().add(l);
            }
        }

        ScrollPane logScroll = new ScrollPane(logLines);
        logScroll.setFitToWidth(true);
        logScroll.setPrefHeight(140);
        logScroll.setMinHeight(140);
        logScroll.setStyle("-fx-background: " + PANEL + "; -fx-background-color: " + PANEL + "; -fx-padding: 0;");

        VBox historySection = new VBox(8, createText("Move history", 14, FontWeight.BOLD, INK), logScroll);

        content.getChildren().addAll(
                scoreSection, createDivider(),
                createEvalGraphSection(), createDivider(),
                createCoachSection(), createDivider(),
                historySection
        );

        rightPanelContainer.getChildren().add(createPanelScroll(content));
    }

    private VBox createCoachSection() {
        VBox section = new VBox(8);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        Label lblMl = createText(controller.isMlModelLoaded() ? "LightGBM model" : "Heuristic estimate",
                11, FontWeight.NORMAL, MUTED);
        HBox header = new HBox(8, createText("Coach", 14, FontWeight.BOLD, INK), sp, lblMl);
        header.setAlignment(Pos.BASELINE_LEFT);
        section.getChildren().add(header);

        if (!controller.isCoachEnabled()) {
            section.getChildren().add(createWrappedText(
                    "The coach is off for tournament play. Select \"Coach off\" at the top to turn it back on.", MUTED));
            return section;
        }

        if (isCoachAnalyzing) {
            section.getChildren().add(createWrappedText("Comparing your move with the AI's best move...", INK));
            return section;
        }

        MoveCoach.CoachReport report = controller.getLastCoachReport();
        if (report == null) {
            section.getChildren().add(createWrappedText(
                    "Play, exchange, or pass. After each turn, the coach grades your move, " +
                    "shows how your win chance changed, and suggests the best move.", MUTED));
            return section;
        }

        // Grade and change in win chance
        Label lblGrade = createText(report.grade.label, 13, FontWeight.BOLD, report.grade.colorHex);
        lblGrade.setStyle("-fx-background-color: " + report.grade.bgHex + "; -fx-background-radius: 3; -fx-padding: 4 10;");

        String deltaStr = String.format("%+.1f%% win chance", report.winProbDeltaPct);
        String deltaColor = (report.winProbDeltaPct >= -1.5) ? "#1D6B45"
                : (report.winProbDeltaPct >= -7.0 ? "#8A5A00" : "#A3271B");

        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox gradeRow = new HBox(8, lblGrade, sp2, createText(deltaStr, 13, FontWeight.BOLD, deltaColor));
        gradeRow.setAlignment(Pos.CENTER_LEFT);

        // Your move compared with the AI's best move
        GridPane compare = new GridPane();
        compare.setHgap(10);
        compare.setVgap(5);
        compare.add(createText("You", 12, FontWeight.BOLD, PLAYER), 0, 0);
        compare.add(createWrappedText(report.playerSummary, INK), 1, 0);
        compare.add(createText("AI best", 12, FontWeight.BOLD, INK), 0, 1);
        compare.add(createWrappedText(report.bestSummary, INK), 1, 1);
        ColumnConstraints nameCol = new ColumnConstraints();
        nameCol.setMinWidth(52);
        ColumnConstraints moveCol = new ColumnConstraints();
        moveCol.setHgrow(Priority.ALWAYS);
        compare.getColumnConstraints().addAll(nameCol, moveCol);

        VBox reasonsBox = new VBox(5);
        for (String r : report.reasons) {
            reasonsBox.getChildren().add(createWrappedText(r, MUTED));
        }

        section.getChildren().addAll(gradeRow, compare, reasonsBox);

        // Show or hide the AI move on the board
        if (!report.bestMoveGhosts.isEmpty()) {
            Button btnShowBest = createButton(
                    showBestMoveOverlay ? "Hide best move" : "Show best move on board",
                    showBestMoveOverlay ? ButtonKind.SELECTED : ButtonKind.SECONDARY
            );
            btnShowBest.setMaxWidth(Double.MAX_VALUE);
            btnShowBest.setDisable(isBotThinking);
            btnShowBest.setOnAction(e -> {
                showBestMoveOverlay = !showBestMoveOverlay;
                refreshBoardUI();
                refreshRightPanelUI();
            });
            section.getChildren().add(btnShowBest);
        }

        return section;
    }

    // =========================================================================
    // WIN CHANCE GRAPH (interactive canvas)
    // =========================================================================
    private VBox createEvalGraphSection() {
        List<GameController.EvalPoint> history = controller.getEvalHistory();
        int latestIdx = history.isEmpty() ? -1 : history.size() - 1;
        GameController.EvalPoint latest = latestIdx >= 0 ? history.get(latestIdx) : null;

        Label lblTitle = createText("Your win chance", 14, FontWeight.BOLD, INK);
        Label lblCurrentPct = createText(formatWinPct(latest), 14, FontWeight.BOLD, winPctColor(latest));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox headerRow = new HBox(8, lblTitle, spacer, lblCurrentPct);
        headerRow.setAlignment(Pos.BASELINE_LEFT);

        Label lblHoverInfo = createText(formatPointInfo(history, latestIdx), 11, FontWeight.NORMAL, MUTED);
        lblHoverInfo.setWrapText(true);
        lblHoverInfo.setMinHeight(Region.USE_PREF_SIZE);

        Canvas canvas = new Canvas(300, 140);
        canvas.setCursor(Cursor.CROSSHAIR);
        drawEvalGraph(canvas, history, -1);

        canvas.setOnMouseMoved(e -> {
            if (history.size() <= 1) return;
            double plotW = canvas.getWidth() - GRAPH_PAD_L - GRAPH_PAD_R;
            double ratio = Math.max(0.0, Math.min(1.0, (e.getX() - GRAPH_PAD_L) / plotW));
            int idx = (int) Math.round(ratio * (history.size() - 1));
            GameController.EvalPoint pt = history.get(idx);

            drawEvalGraph(canvas, history, idx);
            lblCurrentPct.setText(formatWinPct(pt));
            lblCurrentPct.setTextFill(Color.valueOf(winPctColor(pt)));
            lblHoverInfo.setText(formatPointInfo(history, idx));
        });

        canvas.setOnMouseExited(e -> {
            drawEvalGraph(canvas, history, -1);
            lblCurrentPct.setText(formatWinPct(latest));
            lblCurrentPct.setTextFill(Color.valueOf(winPctColor(latest)));
            lblHoverInfo.setText(formatPointInfo(history, latestIdx));
        });

        return new VBox(5, headerRow, lblHoverInfo, canvas);
    }

    private String formatWinPct(GameController.EvalPoint pt) {
        if (pt == null) return "50.0%";
        return String.format("%.1f%%", pt.playerWinProb * 100.0);
    }
    private String winPctColor(GameController.EvalPoint pt) {
        if (pt == null) return MUTED;
        if (pt.playerWinProb > 0.505) return PLAYER;
        if (pt.playerWinProb < 0.495) return botAccent();
        return MUTED;
    }

    private String formatPointInfo(List<GameController.EvalPoint> history, int idx) {
        if (history == null || idx < 0 || idx >= history.size()) return "Start of game";
        GameController.EvalPoint pt = history.get(idx);
        if (pt.turn == 0) {
            return controller.didPlayerMoveFirst()
                    ? "Opening advantage (You move first)"
                    : "Opening advantage (" + controller.getBot().getName() + " moves first)";
        }

        StringBuilder sb = new StringBuilder(pt.summary);
        if (idx > 0) {
            double deltaPct = (pt.playerWinProb - history.get(idx - 1).playerWinProb) * 100.0;
            sb.append(String.format(" (%+.1f%%)", deltaPct));
        }
        if (pt.grade != null) {
            sb.append(" • ").append(pt.grade.label);
        }
        return sb.toString();
    }

    private void drawEvalGraph(Canvas canvas, List<GameController.EvalPoint> history, int hoverIdx) {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();

        double padL = GRAPH_PAD_L, padR = GRAPH_PAD_R, padT = GRAPH_PAD_T, padB = GRAPH_PAD_B;
        double plotW = w - padL - padR;
        double plotH = h - padT - padB;
        double midY = padT + plotH / 2.0;

        gc.clearRect(0, 0, w, h);

        // Plot background
        gc.setFill(Color.WHITE);
        gc.fillRect(padL, padT, plotW, plotH);

        // Horizontal dashed gridlines at 75% and 25%
        gc.save();
        gc.setStroke(Color.valueOf("#E3E7E0"));
        gc.setLineWidth(1.0);
        gc.setLineDashes(3, 3);
        double y75 = padT + plotH * 0.25;
        double y25 = padT + plotH * 0.75;
        gc.strokeLine(padL, y75, padL + plotW, y75);
        gc.strokeLine(padL, y25, padL + plotW, y25);
        gc.restore();

        // Y-axis labels (100 / 75 / 50 / 25 / 0), right-aligned cleanly
        gc.save();
        gc.setFill(Color.valueOf(MUTED));
        gc.setFont(Font.font(UI_FONT, FontWeight.NORMAL, 9));
        gc.setTextAlign(javafx.scene.text.TextAlignment.RIGHT);
        gc.fillText("100", padL - 4, padT + 4);
        gc.fillText("75",  padL - 4, y75 + 3);
        gc.fillText("50",  padL - 4, midY + 3);
        gc.fillText("25",  padL - 4, y25 + 3);
        gc.fillText("0",   padL - 4, padT + plotH + 2);
        gc.restore();

        if (history == null || history.isEmpty()) {
            gc.setStroke(Color.valueOf(RULE));
            gc.setLineWidth(1.0);
            gc.strokeRect(padL, padT, plotW, plotH);
            return;
        }

        int n = history.size();
        double[] xs;
        double[] ys;

        if (n == 1) {
            double y0 = padT + (1.0 - history.get(0).playerWinProb) * plotH;
            xs = new double[]{padL, padL + plotW};
            ys = new double[]{y0, y0};
        } else {
            xs = new double[n];
            ys = new double[n];
            for (int i = 0; i < n; i++) {
                xs[i] = padL + (plotW * i) / (n - 1);
                double p = Math.max(0.0, Math.min(1.0, history.get(i).playerWinProb));
                ys[i] = padT + (1.0 - p) * plotH;
            }
        }

        // 1. Shaded advantage areas
        String botColor = botAccent();
        fillAdvantage(gc, xs, ys, midY, padL, padT, plotW, plotH / 2.0, Color.valueOf(PLAYER));
        fillAdvantage(gc, xs, ys, midY, padL, midY, plotW, plotH / 2.0, Color.valueOf(botColor));

        // 2. Subtle vertical turn ticks & X-axis labels
        if (n > 1) {
            gc.save();
            gc.setFont(Font.font(UI_FONT, FontWeight.NORMAL, 9));
            gc.setTextAlign(javafx.scene.text.TextAlignment.CENTER);
            double lastLabelX = -100.0;

            for (int i = 0; i < n; i++) {
                // Light vertical tick line for every turn when sparse enough
                if (i > 0 && i < n - 1 && (plotW / (n - 1)) >= 14.0) {
                    gc.setStroke(Color.valueOf("#EEF1EC"));
                    gc.setLineWidth(1.0);
                    gc.strokeLine(xs[i], padT, xs[i], padT + plotH);
                }

                // Draw X-axis turn labels without overlapping
                boolean isFirst = (i == 0);
                boolean isLast = (i == n - 1);
                boolean fitsSpacing = (xs[i] - lastLabelX >= 32.0) && (isLast || (xs[n - 1] - xs[i] >= 28.0));

                if (isFirst || isLast || fitsSpacing) {
                    gc.setFill(Color.valueOf(MUTED));
                    String lbl = (history.get(i).turn == 0) ? "Start" : ("T" + history.get(i).turn);
                    // Clamp edge labels slightly inward so they don't clip
                    double labelX = isFirst ? Math.max(padL + 8, xs[i]) : (isLast ? Math.min(padL + plotW - 6, xs[i]) : xs[i]);
                    gc.fillText(lbl, labelX, padT + plotH + 13);
                    lastLabelX = xs[i];
                }
            }
            gc.restore();
        }

        // 3. The 50% equilibrium line
        gc.setStroke(Color.valueOf("#9AA398"));
        gc.setLineWidth(1.0);
        gc.strokeLine(padL, midY, padL + plotW, midY);

        // 4. Hover vertical guide line (drawn BEHIND the line & dots)
        if (hoverIdx >= 0 && hoverIdx < n && n > 1) {
            gc.save();
            gc.setStroke(Color.valueOf(MUTED));
            gc.setLineWidth(1.0);
            gc.setLineDashes(3, 2);
            gc.strokeLine(xs[hoverIdx], padT, xs[hoverIdx], padT + plotH);
            gc.restore();
        }

        // 5. Win chance curve
        gc.setStroke(Color.valueOf(INK));
        gc.setLineWidth(2.0);
        gc.beginPath();
        gc.moveTo(xs[0], ys[0]);
        for (int i = 1; i < xs.length; i++) gc.lineTo(xs[i], ys[i]);
        gc.stroke();

        // 6. Plot markers for EVERY turn (graded turns stand out, bot/ungraded turns stay neat)
        if (n > 1) {
            for (int i = 0; i < n; i++) {
                GameController.EvalPoint pt = history.get(i);
                boolean isHovered = (i == hoverIdx);
                boolean isLatest = (i == n - 1);

                // Focus halo on hover or latest point
                if (isHovered || (hoverIdx < 0 && isLatest)) {
                    double haloR = isHovered ? 7.0 : 5.5;
                    Color haloColor = Color.valueOf(pt.isPlayerMove ? PLAYER : botColor).deriveColor(0, 1, 1, 0.22);
                    gc.setFill(haloColor);
                    gc.fillOval(xs[i] - haloR, ys[i] - haloR, haloR * 2, haloR * 2);
                }

                if (pt.grade != null) {
                    double r = isHovered ? 5.0 : 3.6;
                    gc.setFill(Color.valueOf(pt.grade.colorHex));
                    gc.fillOval(xs[i] - r, ys[i] - r, r * 2, r * 2);
                    gc.setStroke(Color.valueOf(INK));
                    gc.setLineWidth(isHovered ? 1.5 : 1.0);
                    gc.strokeOval(xs[i] - r, ys[i] - r, r * 2, r * 2);
                } else if (i > 0) {
                    // Bot moves or ungraded moves: hollow white dot with colored rim
                    double r = isHovered ? 4.2 : (isLatest ? 3.2 : 2.5);
                    gc.setFill(Color.WHITE);
                    gc.fillOval(xs[i] - r, ys[i] - r, r * 2, r * 2);
                    gc.setStroke(Color.valueOf(pt.isPlayerMove ? PLAYER : botColor));
                    gc.setLineWidth(isHovered ? 1.8 : 1.3);
                    gc.strokeOval(xs[i] - r, ys[i] - r, r * 2, r * 2);
                }
            }
        }

        // 7. Crisp outer border around plot area
        gc.setStroke(Color.valueOf(RULE));
        gc.setLineWidth(1.0);
        gc.strokeRect(padL, padT, plotW, plotH);
    }
    private void fillAdvantage(GraphicsContext gc, double[] xs, double[] ys, double midY,
                               double x, double y, double width, double height, Color color) {
        gc.save();
        gc.beginPath();
        gc.rect(x, y, width, height);
        gc.clip();
        gc.beginPath();
        gc.moveTo(xs[0], midY);
        for (int i = 0; i < xs.length; i++) gc.lineTo(xs[i], ys[i]);
        gc.lineTo(xs[xs.length - 1], midY);
        gc.closePath();
        gc.setFill(color.deriveColor(0, 1, 1, 0.28));
        gc.fill();
        gc.restore();
    }

    // =========================================================================
    // ACTION HANDLERS & BACKGROUND AI PIPELINE (No UI Freeze)
    // =========================================================================
    private void handleSubmitAction() {
        if (controller.getCurrentTurnPlacements().isEmpty()) {
            showWarningAlert("No tiles placed", "Place at least one tile on the board, then select Play equation.");
            return;
        }

        for (GameController.PlacementRecord record : controller.getCurrentTurnPlacements()) {
            Tile tile = record.tile;
            String face = tile.getFaceValue();

            if (face.equals("+/-") || face.equals("x/÷") || face.equals("×/÷") || face.isEmpty()) {
                List<String> choices = new ArrayList<>();
                if (face.equals("+/-")) {
                    choices.add("+");
                    choices.add("-");
                } else if (face.equals("x/÷") || face.equals("×/÷")) {
                    choices.add("x");
                    choices.add("÷");
                } else {
                    for (int i = 0; i <= 20; i++) choices.add(String.valueOf(i));
                    choices.addAll(List.of("+", "-", "x", "÷", "="));
                }

                ChoiceDialog<String> dialog = new ChoiceDialog<>(choices.get(0), choices);
                dialog.setTitle("Select Special Tile Value");
                dialog.setHeaderText("Special tile at (" + record.row + ", " + record.col + ")");
                dialog.setContentText("Choose the number or operator for this tile:");

                Optional<String> result = dialog.showAndWait();
                if (result.isPresent()) {
                    tile.setChosenValue(result.get());
                } else {
                    for (GameController.PlacementRecord r : controller.getCurrentTurnPlacements()) {
                        r.tile.setChosenValue(null);
                    }
                    return;
                }
            }
        }

        int turnScore = controller.submitPlayerMove();
        if (turnScore >= 0) {
            clearSelection();
            onPlayerTurnCompleted();
        } else {
            for (GameController.PlacementRecord record : controller.getCurrentTurnPlacements()) {
                record.tile.setChosenValue(null);
            }
            showWarningAlert("Invalid Equation",
                    "The math doesn't work out, or a tile placement breaks the rules. Check your tiles and try again.");
        }
    }

    private void handleSwapAction() {
        int bagRem = controller.getRemainingTilesCount();

        if (!isSwapping) {
            if (!controller.canSwap()) {
                showWarningAlert("Cannot Exchange Tiles",
                        "You can only exchange when the bag has at least "
                                + GameController.MIN_BAG_TO_SWAP + " tiles. Tiles in the bag now: " + bagRem + ".");
                return;
            }
            isSwapping = true;
            selectedTilesToSwap.clear();
            controller.recallAllTiles();
            clearSelection();
            refreshUI();
        } else {
            if (selectedTilesToSwap.isEmpty()) {
                isSwapping = false;
                refreshUI();
                return;
            }
            int maxAllowed = controller.getMaxSwappableTiles();
            if (selectedTilesToSwap.size() > maxAllowed) {
                showWarningAlert("Too Many Tiles Selected",
                        "Tiles selected: " + selectedTilesToSwap.size()
                                + ". Tiles in the bag: " + bagRem
                                + ". You can exchange up to " + maxAllowed + ".");
                return;
            }

            boolean swapped = controller.swapTiles(selectedTilesToSwap);
            if (swapped) {
                isSwapping = false;
                selectedTilesToSwap.clear();
                onPlayerTurnCompleted();
            } else {
                showWarningAlert("Cannot Exchange Tiles", "Tiles can't be exchanged this turn.");
            }
        }
    }

    private void onPlayerTurnCompleted() {
        final int mySession = sessionCounter.get();
        final MoveCoach.TurnSnapshot snap = controller.consumePendingCoachSnapshot();
        final boolean runCoach = controller.isCoachEnabled() && snap != null;
        final boolean shouldRunBot = !controller.isGameOver();

        showBestMoveOverlay = false;
        isCoachAnalyzing = runCoach;
        isBotThinking = shouldRunBot;
        refreshUI();

        if (controller.isGameOver() && !runCoach) {
            showGameOverDialog();
            return;
        }

        Thread worker = new Thread(() -> {
            try {
                // Step 1: the coach analyzes the player's turn on a board snapshot
                if (runCoach) {
                    MoveCoach.CoachReport report = controller.analyzeSnapshot(snap);
                    Platform.runLater(() -> {
                        if (sessionCounter.get() != mySession) return;
                        controller.setLastCoachReport(report);
                        isCoachAnalyzing = false;
                        refreshRightPanelUI();
                    });
                }

                // Step 2: the bot takes its turn without blocking the UI
                if (shouldRunBot) {
                    Thread.sleep(250);
                    if (sessionCounter.get() != mySession) return;

                    controller.executeBotTurn();

                    Platform.runLater(() -> {
                        if (sessionCounter.get() != mySession) return;
                        isBotThinking = false;
                        refreshUI();
                        if (controller.isGameOver()) {
                            showGameOverDialog();
                        }
                    });
                } else {
                    Platform.runLater(() -> {
                        if (sessionCounter.get() != mySession) return;
                        showGameOverDialog();
                    });
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "amath-ai-worker");
        worker.setDaemon(true);
        worker.start();
    }

    // =========================================================================
    // UI COMPONENT FACTORIES
    // =========================================================================
    private StackPane createCellUI(CellType type, Tile tile, boolean isSelectedInRack,
                                   boolean isNewlyPlaced, boolean isSelectedOnBoard,
                                   boolean isLastBotTile, MoveCoach.MoveGhost ghost) {
        StackPane cell = new StackPane();
        cell.setPrefSize(CELL_SIZE, CELL_SIZE);

        if (tile != null) {
            String face = TILE_FACE;
            String edge = TILE_EDGE;

            if (isSelectedInRack || isSelectedOnBoard) {
                face = "#FFE27A";
                edge = "#9A7400";
            } else if (isNewlyPlaced) {
                face = "#D5E4FF";
                edge = PLAYER;
            } else if (isLastBotTile) {
                face = botTint();
                edge = botAccent();
            }

            cell.setStyle(tileStyle(face, edge, 3));

            boolean hasChosen = (tile.getChosenValue() != null);
            String displayText = hasChosen ? tile.getChosenValue() : tile.getFaceValue();

            Label label = new Label(displayText);
            label.setFont(Font.font(NUM_FONT, FontWeight.BOLD, displayText.length() >= 3 ? 12 : 18));
            label.setTextFill(Color.valueOf(hasChosen ? "#A3271B" : INK));
            StackPane.setMargin(label, new Insets(0, 3, 5, 0));
            cell.getChildren().add(label);

            Label scoreLabel = new Label(String.valueOf(tile.getScore()));
            scoreLabel.setFont(Font.font(UI_FONT, FontWeight.BOLD, 8));
            scoreLabel.setTextFill(Color.valueOf("#5E5640"));
            StackPane.setAlignment(scoreLabel, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(scoreLabel, new Insets(0, 3, 3, 0));
            cell.getChildren().add(scoreLabel);

        } else {
            String bgColor = SQUARE;
            String text = "";
            String textColor = "#FFFFFF";

            switch (type) {
                case START:            bgColor = "#E9E4D2"; text = "★";  textColor = BOARD; break;
                case TRIPLE_EQUATIONS: bgColor = TRIPLE_EQ;  text = "3E"; break;
                case DOUBLE_EQUATIONS: bgColor = DOUBLE_EQ;  text = "2E"; textColor = INK; break;
                case TRIPLE_PIECE:     bgColor = TRIPLE_PC;  text = "3P"; break;
                case DOUBLE_PIECE:     bgColor = DOUBLE_PC;  text = "2P"; textColor = INK; break;
                default: break;
            }

            cell.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: 2;");

            if (!text.isEmpty()) {
                Label label = new Label(text);
                label.setFont(Font.font(NUM_FONT, FontWeight.BOLD, type == CellType.START ? 17 : 12));
                label.setTextFill(Color.valueOf(textColor));
                cell.getChildren().add(label);
            }
        }

        // Overlay showing where the AI suggests placing its tiles
        if (ghost != null) {
            StackPane overlay = new StackPane();
            overlay.setStyle(
                    "-fx-background-color: rgba(255,255,255,0.92); -fx-background-radius: 3; " +
                    "-fx-border-color: " + PLAYER + "; -fx-border-radius: 3; -fx-border-width: 2; " +
                    "-fx-border-style: segments(4, 3);"
            );
            Label gLbl = new Label(ghost.displayValue);
            gLbl.setFont(Font.font(NUM_FONT, FontWeight.BOLD, ghost.displayValue.length() >= 3 ? 11 : 17));
            gLbl.setTextFill(Color.valueOf(ghost.isBlank ? "#A3271B" : PLAYER));
            overlay.getChildren().add(gLbl);
            cell.getChildren().add(overlay);
        }

        return cell;
    }

    /** Flat tile face with a darker lower lip, so it reads as a physical piece. */
    private static String tileStyle(String face, String edge, int lip) {
        return "-fx-background-color: " + edge + ", " + face + "; " +
                "-fx-background-insets: 0, 0 0 " + lip + " 0; " +
                "-fx-background-radius: 4, 3;";
    }

    /** One column of the score sheet. The side to move gets a solid fill. */
    private VBox createScoreColumn(String name, String badge, int score, boolean isActive, String accentHex) {
        VBox box = new VBox(1);
        box.setPadding(new Insets(8, 12, 8, 12));
        box.setStyle("-fx-background-color: " + (isActive ? accentHex : "transparent") + "; " +
                "-fx-border-color: " + accentHex + "; -fx-border-width: 0 0 3 0;");

        Label lblName = createText(name, 12, FontWeight.BOLD, isActive ? "#FFFFFF" : accentHex);
        if (badge != null && !badge.isEmpty()) {
            Label lblBadge = new Label(badge);
            lblBadge.setFont(Font.font(UI_FONT, FontWeight.BOLD, 9));
            lblBadge.setTextFill(Color.valueOf(isActive ? "#FFFFFF" : accentHex));
            lblBadge.setStyle(
                    "-fx-background-color: " + (isActive ? "rgba(0,0,0,0.22)" : botTint()) + "; " +
                    "-fx-background-radius: 3; -fx-padding: 1 5;"
            );
            HBox titleRow = new HBox(5, lblName, lblBadge);
            titleRow.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().add(titleRow);
        } else {
            box.getChildren().add(lblName);
        }

        Label lblScore = new Label(String.valueOf(score));
        lblScore.setFont(Font.font(NUM_FONT, FontWeight.BOLD, 40));
        lblScore.setTextFill(Color.valueOf(isActive ? "#FFFFFF" : INK));

        box.getChildren().add(lblScore);
        box.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    /** Compact 1-line live telemetry strip under the right scoreboard. */
    private HBox createEngineTelemetryStrip(String botColor) {
        Region dot = new Region();
        dot.setMinSize(7, 7);
        dot.setPrefSize(7, 7);
        dot.setMaxSize(7, 7);
        dot.setStyle("-fx-background-color: " + (isBotThinking ? botColor : MUTED) + "; -fx-background-radius: 4;");

        String text = isBotThinking ? "Thinking..." : controller.getLastEngineTelemetry();
        Label lbl = new Label(text);
        lbl.setFont(Font.font(MONO_FONT, isBotThinking ? FontWeight.BOLD : FontWeight.NORMAL, 11));
        lbl.setTextFill(Color.valueOf(isBotThinking ? botColor : MUTED));
        lbl.setWrapText(false);

        HBox strip = new HBox(7, dot, lbl);
        strip.setAlignment(Pos.CENTER_LEFT);
        strip.setPadding(new Insets(4, 8, 4, 8));
        strip.setStyle(
                "-fx-background-color: " + (isBotThinking ? botTint() : "#FFFFFF") + "; " +
                "-fx-background-radius: 4; " +
                "-fx-border-color: " + (isBotThinking ? botColor : RULE) + "; " +
                "-fx-border-radius: 4;"
        );
        return strip;
    }

    private Label createText(String text, double size, FontWeight weight, String colorHex) {
        Label lbl = new Label(text);
        lbl.setFont(Font.font(UI_FONT, weight, size));
        lbl.setTextFill(Color.valueOf(colorHex));
        return lbl;
    }

    private Label createWrappedText(String text, String colorHex) {
        Label lbl = createText(text, 12, FontWeight.NORMAL, colorHex);
        lbl.setWrapText(true);
        lbl.setMinHeight(Region.USE_PREF_SIZE);
        return lbl;
    }

    private Region createDivider() {
        Region line = new Region();
        line.setMinHeight(1);
        line.setPrefHeight(1);
        line.setMaxHeight(1);
        line.setStyle("-fx-background-color: " + RULE + ";");
        return line;
    }

    private ScrollPane createPanelScroll(VBox content) {
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setStyle("-fx-background: " + PANEL + "; -fx-background-color: " + PANEL + "; -fx-padding: 0;");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return scroll;
    }

    private Button createButton(String text, ButtonKind kind) {
        Button btn = new Button(text);
        btn.setFont(Font.font(UI_FONT, FontWeight.BOLD, 13));

        String fill = PANEL, border = "#8E968C", textHex = INK;
        if (kind == ButtonKind.PRIMARY) {
            fill = PLAYER;
            border = PLAYER;
            textHex = "#FFFFFF";
        } else if (kind == ButtonKind.SELECTED) {
            fill = INK;
            border = INK;
            textHex = "#FFFFFF";
        }

        btn.setTextFill(Color.valueOf(textHex));
        String base = "-fx-background-color: " + fill + "; -fx-background-radius: 3; " +
                "-fx-border-color: " + border + "; -fx-border-radius: 3; -fx-padding: 7 14;";
        btn.setStyle(base);
        btn.setMinWidth(Region.USE_PREF_SIZE);
        btn.setCursor(Cursor.HAND);
        btn.setOnMouseEntered(e -> btn.setOpacity(0.82));
        btn.setOnMouseExited(e -> btn.setOpacity(1.0));
        return btn;
    }

    private boolean canInteract() {
        return controller.isPlayerTurn() && !controller.isGameOver() && !isBotThinking;
    }

    private void clearSelection() {
        selectedRackIndex = null;
        selectedBoardRow = null;
        selectedBoardCol = null;
    }

    private void showWarningAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    private void showGameOverDialog() {
        GameOverDialog.Action action = GameOverDialog.showAndWait(primaryStage, controller, UI_FONT, NUM_FONT);
        if (action == GameOverDialog.Action.REMATCH) {
            startNewGame(selectedBotProfile, selectedFirstMover, controller.isCoachEnabled());
        } else if (action == GameOverDialog.Action.NEW_OPPONENT) {
            openNewGameDialog();
        }
    }
    // =========================================================================
    // LEFT PANEL: TILE TRACKER (Unseen = Bag + Bot Rack)
    // =========================================================================
    private void refreshTileTrackerUI() {
        leftPanelContainer.getChildren().clear();

        Map<String, Integer> unseen = controller.getUnseenTileCounts();
        Map<String, Integer> totals = GameController.getTotalTileDistribution();

        int bagRem = controller.getRemainingTilesCount();
        int botRackCnt = controller.getBot().getRack().size();
        int totalUnseen = 0;
        int numRem = 0, opRem = 0, eqRem = 0, blankRem = 0;

        for (Map.Entry<String, Integer> e : unseen.entrySet()) {
            int cnt = e.getValue();
            String k = e.getKey();
            totalUnseen += cnt;
            if (k.equals("BLANK")) blankRem += cnt;
            else if (k.equals("=")) eqRem += cnt;
            else if (k.equals("+") || k.equals("-") || k.equals("x") || k.equals("÷")
                    || k.equals("+/-") || k.equals("x/÷")) opRem += cnt;
            else numRem += cnt;
        }

        VBox content = new VBox(11);
        content.setPadding(new Insets(14));

        // --- Header ---
        HBox header = new HBox(8);
        header.setAlignment(Pos.CENTER_LEFT);
        Label lblTitle = new Label("TILE TRACKER");
        lblTitle.setFont(Font.font(UI_FONT, FontWeight.EXTRA_BOLD, 12));
        lblTitle.setTextFill(Color.valueOf(INK));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label lblTotalBadge = createText(totalUnseen + " / 100", 11, FontWeight.BOLD, "#FFFFFF");
        lblTotalBadge.setStyle("-fx-background-color: " + PLAYER + "; -fx-background-radius: 6; -fx-padding: 3 8;");
        header.getChildren().addAll(lblTitle, spacer, lblTotalBadge);

        Label lblSub = new Label(String.format("Unseen = Bag (%d) + %s (%d)",
                bagRem, controller.getBot().getName(), botRackCnt));
        lblSub.setFont(Font.font(UI_FONT, FontWeight.NORMAL, 11));
        lblSub.setTextFill(Color.valueOf(MUTED));

        // --- Quick Category Summary Pills ---
        HBox summaryRow = new HBox(5);
        summaryRow.setAlignment(Pos.CENTER);
        summaryRow.getChildren().addAll(
                createTrackerSummaryPill("NUM", numRem, INK),
                createTrackerSummaryPill("OP", opRem, PLAYER),
                createTrackerSummaryPill("=", eqRem, BOARD),
                createTrackerSummaryPill("BLK", blankRem, botAccent())
        );

        // --- Section 1: Single Digits (0-9) [2 cols x 5 rows] ---
        Label lblSec1 = createSectionLabel("SINGLE DIGITS (0 – 9)");
        GridPane singleGrid = new GridPane();
        singleGrid.setHgap(6);
        singleGrid.setVgap(5);
        for (int i = 0; i <= 9; i++) {
            String key = String.valueOf(i);
            HBox chip = createTileCountChip(key, key, unseen.getOrDefault(key, 0),
                    totals.getOrDefault(key, 0), TILE_FACE, INK, TILE_EDGE);
            GridPane.setHgrow(chip, Priority.ALWAYS);
            singleGrid.add(chip, i % 2, i / 2);
        }

        // --- Section 2: Double Digits (10-20) [3 cols x 4 rows] ---
        Label lblSec2 = createSectionLabel("DOUBLE DIGITS (10 – 20)");
        GridPane doubleGrid = new GridPane();
        doubleGrid.setHgap(5);
        doubleGrid.setVgap(5);
        for (int i = 10; i <= 20; i++) {
            String key = String.valueOf(i);
            int idx = i - 10;
            HBox chip = createTileCountChip(key, key, unseen.getOrDefault(key, 0),
                    totals.getOrDefault(key, 0), TILE_FACE, INK, TILE_EDGE);
            GridPane.setHgrow(chip, Priority.ALWAYS);
            doubleGrid.add(chip, idx % 3, idx / 3);
        }

        // --- Section 3: Special & Operators [2 cols x 4 rows] ---
        Label lblSec3 = createSectionLabel("OPERATORS & SPECIAL");
        GridPane opGrid = new GridPane();
        opGrid.setHgap(6);
        opGrid.setVgap(5);
        String[][] opDefs = {
                {"BLANK", "BLK"}, {"=", "="}, {"+", "+"}, {"-", "-"},
                {"x", "×"}, {"÷", "÷"}, {"+/-", "+/-"}, {"x/÷", "×/÷"}
        };
        for (int i = 0; i < opDefs.length; i++) {
            String[] d = opDefs[i];
            HBox chip = createTileCountChip(d[0], d[1], unseen.getOrDefault(d[0], 0),
                    totals.getOrDefault(d[0], 0), TILE_FACE, INK, TILE_EDGE);
            GridPane.setHgrow(chip, Priority.ALWAYS);
            opGrid.add(chip, i % 2, i / 2);
        }

        content.getChildren().addAll(
                header, lblSub, summaryRow,
                lblSec1, singleGrid,
                lblSec2, doubleGrid,
                lblSec3, opGrid
        );

        leftPanelContainer.getChildren().add(createPanelScroll(content));
    }

    private Label createSectionLabel(String title) {
        Label lbl = new Label(title);
        lbl.setFont(Font.font(UI_FONT, FontWeight.BOLD, 10));
        lbl.setTextFill(Color.valueOf(MUTED));
        lbl.setPadding(new Insets(4, 0, 0, 2));
        return lbl;
    }

    private VBox createTrackerSummaryPill(String title, int count, String valueColorHex) {
        VBox pill = new VBox(1);
        pill.setAlignment(Pos.CENTER);
        pill.setPadding(new Insets(5, 8, 5, 8));
        pill.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 8; " +
                "-fx-border-color: " + RULE + "; -fx-border-radius: 8;");
        HBox.setHgrow(pill, Priority.ALWAYS);

        Label lTitle = new Label(title);
        lTitle.setFont(Font.font(UI_FONT, FontWeight.BOLD, 9));
        lTitle.setTextFill(Color.valueOf(MUTED));

        Label lVal = new Label(String.valueOf(count));
        lVal.setFont(Font.font(NUM_FONT, FontWeight.BOLD, 13));
        lVal.setTextFill(Color.valueOf(count == 0 ? MUTED : valueColorHex));

        pill.getChildren().addAll(lTitle, lVal);
        return pill;
    }

    private HBox createTileCountChip(String key, String display, int remaining, int max,
                                     String tileBgHex, String tileFgHex, String tileBorderHex) {
        boolean empty = (remaining == 0);

        HBox row = new HBox(6);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(3, 7, 3, 4));
        row.setStyle(
                "-fx-background-color: #FFFFFF; " +
                "-fx-background-radius: 7; " +
                "-fx-border-color: " + RULE + "; " +
                "-fx-border-radius: 7; -fx-border-width: 1;"
        );
        if (empty) {
            row.setOpacity(0.4);
        }

        // Mini tile on the left
        StackPane miniTile = new StackPane();
        miniTile.setMinSize(26, 22);
        miniTile.setPrefSize(26, 22);
        miniTile.setStyle(
                "-fx-background-color: " + tileBorderHex + ", " + tileBgHex + "; " +
                "-fx-background-insets: 0, 1 1 3 1; -fx-background-radius: 5, 4;"
        );
        Label lblFace = new Label(display);
        lblFace.setFont(Font.font(UI_FONT, FontWeight.EXTRA_BOLD, display.length() >= 3 ? 9 : 11));
        lblFace.setTextFill(Color.valueOf(tileFgHex));
        miniTile.getChildren().add(lblFace);

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        // Remaining count on the right
        Label lblCnt = new Label(String.valueOf(remaining));
        lblCnt.setFont(Font.font(NUM_FONT, FontWeight.BOLD, 13));
        String cntColor = empty ? MUTED : (key.equals("BLANK") ? botAccent() : (key.equals("=") ? BOARD : INK));
        lblCnt.setTextFill(Color.valueOf(cntColor));

        row.getChildren().addAll(miniTile, sp, lblCnt);
        return row;
    }

    public static void main(String[] args) {
        launch(args);
    }
}