package com.wachirawit.amath.ui;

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
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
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

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class MainView extends Application {

    private static final double CELL_SIZE = 35.0;
    private static final double EVAL_BAR_HEIGHT = 530.0;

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
    private final AtomicInteger sessionCounter = new AtomicInteger(0);

    @Override
    public void start(Stage primaryStage) {
        controller = new GameController();

        root = new BorderPane();
        root.setStyle("-fx-background-color: #0F172A;");

        // Center workspace: Eval Bar + Board + Rack/Actions
        evalBarContainer = new VBox(6);
        evalBarContainer.setAlignment(Pos.CENTER);

        gridPane = new GridPane();
        gridPane.setHgap(2);
        gridPane.setVgap(2);
        gridPane.setAlignment(Pos.CENTER);

        VBox boardFrame = new VBox(gridPane);
        boardFrame.setPadding(new Insets(10, 12, 12, 8));
        boardFrame.setAlignment(Pos.CENTER);
        boardFrame.setStyle(
                "-fx-background-color: #1E293B; -fx-background-radius: 14; " +
                "-fx-border-color: #334155; -fx-border-radius: 14; -fx-border-width: 1.5; " +
                "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 18, 0, 0, 6);"
        );

        HBox boardAndEval = new HBox(14, evalBarContainer, boardFrame);
        boardAndEval.setAlignment(Pos.CENTER);

        bottomDock = new VBox(10);
        bottomDock.setAlignment(Pos.CENTER);

        VBox centerWorkspace = new VBox(12, boardAndEval, bottomDock);
        centerWorkspace.setAlignment(Pos.CENTER);
        centerWorkspace.setPadding(new Insets(12, 16, 14, 16));

        ScrollPane centerScroll = new ScrollPane(centerWorkspace);
        centerScroll.setFitToWidth(true);
        centerScroll.setFitToHeight(true);
        centerScroll.setStyle("-fx-background: #0F172A; -fx-background-color: #0F172A; -fx-border-color: transparent;");

        rightPanelContainer = new VBox();
        rightPanelContainer.setPrefWidth(365);
        rightPanelContainer.setStyle("-fx-background-color: #1E293B; -fx-border-color: #334155; -fx-border-width: 0 0 0 1;");

        root.setCenter(centerScroll);
        root.setRight(rightPanelContainer);

        refreshUI();

        Scene scene = new Scene(root, 1240, 810);
        primaryStage.setTitle("A-Math AI Studio v1.0 — Training & Coach Edition");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void startNewGame() {
        sessionCounter.incrementAndGet();
        boolean keepCoachSetting = controller.isCoachEnabled();
        controller = new GameController();
        controller.setCoachEnabled(keepCoachSetting);

        isSwapping = false;
        isCoachAnalyzing = false;
        isBotThinking = false;
        showBestMoveOverlay = false;
        selectedTilesToSwap.clear();
        clearSelection();
        refreshUI();
    }

    private void refreshUI() {
        root.setTop(createTopHeader());
        refreshEvalBarUI();
        refreshBoardUI();
        refreshBottomDockUI();
        refreshRightPanelUI();
    }

    // =========================================================================
    // TOP HEADER BAR
    // =========================================================================
    private HBox createTopHeader() {
        HBox header = new HBox(12);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(10, 18, 10, 18));
        header.setStyle("-fx-background-color: #1E293B; -fx-border-color: #334155; -fx-border-width: 0 0 1 0;");

        Label lblLogo = new Label("A-MATH AI STUDIO");
        lblLogo.setFont(Font.font("Segoe UI", FontWeight.EXTRA_BOLD, 16));
        lblLogo.setTextFill(Color.valueOf("#F8FAFC"));

        Label lblVer = createBadge("v1.0", "#38BDF8", "#0C4A6E");

        // Status Pill
        String statusText;
        String statusFg;
        String statusBg;
        if (controller.isGameOver()) {
            statusText = "● GAME OVER";
            statusFg = "#60A5FA";
            statusBg = "#1E3A8A";
        } else if (isBotThinking) {
            statusText = "● BOT THINKING...";
            statusFg = "#FB923C";
            statusBg = "#7C2D12";
        } else if (isSwapping) {
            statusText = "● EXCHANGE MODE";
            statusFg = "#FACC15";
            statusBg = "#713F12";
        } else {
            statusText = "● YOUR TURN";
            statusFg = "#34D399";
            statusBg = "#064E3B";
        }
        Label lblStatus = createBadge(statusText, statusFg, statusBg);

        Label lblBag = createBadge("BAG: " + controller.getRemainingTilesCount(), "#CBD5E1", "#334155");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        boolean coachOn = controller.isCoachEnabled();
        Button btnCoachToggle = createStyledButton(
                coachOn ? "AI Coach: ON" : "AI Coach: OFF",
                coachOn ? "#0EA5E9" : "#475569", "#FFFFFF", 12
        );
        btnCoachToggle.setOnAction(e -> {
            controller.setCoachEnabled(!controller.isCoachEnabled());
            if (!controller.isCoachEnabled()) showBestMoveOverlay = false;
            refreshUI();
        });

        Button btnNewGame = createStyledButton("New Game", "#334155", "#F8FAFC", 12);
        btnNewGame.setOnAction(e -> startNewGame());

        Button btnExit = createStyledButton("Exit", "#475569", "#E2E8F0", 12);
        btnExit.setOnAction(e -> Platform.exit());

        header.getChildren().addAll(lblLogo, lblVer, lblStatus, lblBag, spacer, btnCoachToggle, btnNewGame, btnExit);
        return header;
    }

    // =========================================================================
    // VERTICAL EVAL BAR (Win Probability from LightGBM)
    // =========================================================================
    private void refreshEvalBarUI() {
        evalBarContainer.getChildren().clear();

        double pWin = Math.max(0.02, Math.min(0.98, controller.getPlayerWinProb()));
        if (controller.isGameOver()) {
            pWin = controller.getPlayerWinProb();
        }
        int playerPct = (int) Math.round(controller.getPlayerWinProb() * 100.0);
        int botPct = 100 - playerPct;

        Label lblBotPct = new Label(botPct + "%");
        lblBotPct.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblBotPct.setTextFill(Color.valueOf("#F87171"));

        double playerHeight = EVAL_BAR_HEIGHT * pWin;
        double botHeight = EVAL_BAR_HEIGHT - playerHeight;

        Region botFill = new Region();
        botFill.setPrefWidth(22);
        botFill.setMinHeight(botHeight);
        botFill.setPrefHeight(botHeight);
        botFill.setMaxHeight(botHeight);
        botFill.setStyle("-fx-background-color: linear-gradient(to bottom, #DC2626, #EF4444);");

        Region midLine = new Region();
        midLine.setPrefSize(22, 1.5);
        midLine.setStyle("-fx-background-color: #F8FAFC;");

        Region playerFill = new Region();
        playerFill.setPrefWidth(22);
        playerFill.setMinHeight(playerHeight);
        playerFill.setPrefHeight(playerHeight);
        playerFill.setMaxHeight(playerHeight);
        playerFill.setStyle("-fx-background-color: linear-gradient(to top, #059669, #10B981);");

        VBox barTrack = new VBox(botFill, playerFill);
        barTrack.setAlignment(Pos.CENTER);
        barTrack.setPrefSize(22, EVAL_BAR_HEIGHT);
        barTrack.setMaxSize(22, EVAL_BAR_HEIGHT);
        barTrack.setStyle(
                "-fx-background-color: #0F172A; -fx-border-color: #475569; -fx-border-width: 1.5; " +
                "-fx-border-radius: 6; -fx-background-radius: 6;"
        );

        // เส้นขีดกลาง 50%
        StackPane barStack = new StackPane(barTrack, midLine);
        barStack.setAlignment(Pos.CENTER);

        Label lblPlayerPct = new Label(playerPct + "%");
        lblPlayerPct.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblPlayerPct.setTextFill(Color.valueOf("#34D399"));

        Label lblCaption = new Label("WIN%");
        lblCaption.setFont(Font.font("Segoe UI", FontWeight.BOLD, 9));
        lblCaption.setTextFill(Color.valueOf("#64748B"));

        evalBarContainer.getChildren().addAll(lblBotPct, barStack, lblPlayerPct, lblCaption);
    }

    // =========================================================================
    // 15x15 BOARD + COORDINATES + AI BEST MOVE GHOST OVERLAY
    // =========================================================================
    private void refreshBoardUI() {
        gridPane.getChildren().clear();

        // Map พิกัด Ghost ถ้าผู้เล่นเปิดโหมดดูท่า AI
        Map<String, MoveCoach.MoveGhost> ghostMap = new HashMap<>();
        if (showBestMoveOverlay && controller.getLastCoachReport() != null) {
            for (MoveCoach.MoveGhost g : controller.getLastCoachReport().bestMoveGhosts) {
                ghostMap.put(g.row + "," + g.col, g);
            }
        }

        // หัวคอลัมน์ 0-14
        for (int c = 0; c < 15; c++) {
            Label colLbl = new Label(String.valueOf(c));
            colLbl.setFont(Font.font("Consolas", FontWeight.BOLD, 10));
            colLbl.setTextFill(Color.valueOf("#64748B"));
            colLbl.setPrefWidth(CELL_SIZE);
            colLbl.setAlignment(Pos.CENTER);
            gridPane.add(colLbl, c + 1, 0);
        }

        for (int r = 0; r < 15; r++) {
            // หัวแถว 0-14
            Label rowLbl = new Label(String.valueOf(r));
            rowLbl.setFont(Font.font("Consolas", FontWeight.BOLD, 10));
            rowLbl.setTextFill(Color.valueOf("#64748B"));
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
            Label lblSwapHint = new Label("โหมดเปลี่ยนเบี้ย: คลิกเลือกเบี้ยที่ต้องการเปลี่ยน (" +
                    selectedTilesToSwap.size() + " / สูงสุด " + controller.getMaxSwappableTiles() + " ตัว) แล้วกด Confirm");
            lblSwapHint.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
            lblSwapHint.setTextFill(Color.valueOf("#FACC15"));
            bottomDock.getChildren().add(lblSwapHint);
        }

        rackBox = new HBox(8);
        rackBox.setAlignment(Pos.CENTER);
        rackBox.setPadding(new Insets(10, 18, 10, 18));
        rackBox.setMinHeight(58);
        rackBox.setMaxWidth(540);
        rackBox.setStyle(
                "-fx-background-color: #1E293B; -fx-background-radius: 12; " +
                "-fx-border-color: " + (isSwapping ? "#FACC15" : "#475569") + "; " +
                "-fx-border-radius: 12; -fx-border-width: 1.5;"
        );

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
                tileUI.setStyle(
                        "-fx-background-color: #FEF08A; -fx-background-radius: 7; " +
                        "-fx-border-color: #EF4444; -fx-border-radius: 7; -fx-border-width: 3;"
                );
                tileUI.setTranslateY(-5);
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

        // Action Toolbar ใต้แร็ค
        HBox actionBar = new HBox(10);
        actionBar.setAlignment(Pos.CENTER);

        Button btnSubmit = createStyledButton("✓ Submit Equation", "#10B981", "#FFFFFF", 13);
        Button btnSwap = createStyledButton(
                isSwapping ? "✓ Confirm Swap" : "⇄ Exchange",
                isSwapping ? "#10B981" : "#F59E0B",
                isSwapping ? "#FFFFFF" : "#1E293B", 12
        );
        Button btnShuffle = createStyledButton("⇋ Shuffle", "#475569", "#F8FAFC", 12);
        Button btnRecall = createStyledButton("↓ Recall", "#EF4444", "#FFFFFF", 12);
        Button btnPass = createStyledButton("➔ Pass", "#334155", "#CBD5E1", 12);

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
    // RIGHT PANEL: SCOREBOARD + AI COACH FEEDBACK + MOVE LOG
    // =========================================================================
    private void refreshRightPanelUI() {
        rightPanelContainer.getChildren().clear();

        VBox content = new VBox(14);
        content.setPadding(new Insets(16));

        // 1. Scoreboard Card
        VBox scoreCard = new VBox(10);
        scoreCard.setPadding(new Insets(14));
        scoreCard.setStyle("-fx-background-color: #0F172A; -fx-background-radius: 12; -fx-border-color: #334155; -fx-border-radius: 12;");

        int diff = controller.getPlayer().getScore() - controller.getBot().getScore();
        String diffText = (diff == 0) ? "TIED" : String.format("%+d", diff);
        String diffColor = (diff > 0) ? "#34D399" : (diff < 0 ? "#F87171" : "#94A3B8");

        HBox scoreHeader = new HBox();
        scoreHeader.setAlignment(Pos.CENTER_LEFT);
        Label lblScoreTitle = new Label("SCOREBOARD");
        lblScoreTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblScoreTitle.setTextFill(Color.valueOf("#94A3B8"));
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        Label lblDiff = new Label("Spread: " + diffText);
        lblDiff.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
        lblDiff.setTextFill(Color.valueOf(diffColor));
        scoreHeader.getChildren().addAll(lblScoreTitle, sp, lblDiff);

        HBox scoreTiles = new HBox(10);
        VBox pBox = createMiniScoreCard("YOU", controller.getPlayer().getScore(),
                controller.isPlayerTurn() && !controller.isGameOver(), "#10B981");
        VBox bBox = createMiniScoreCard("BOT (V1)", controller.getBot().getScore(),
                !controller.isPlayerTurn() && !controller.isGameOver(), "#F97316");
        HBox.setHgrow(pBox, Priority.ALWAYS);
        HBox.setHgrow(bBox, Priority.ALWAYS);
        scoreTiles.getChildren().addAll(pBox, bBox);

        Label lblLastBot = new Label(controller.getLastBotSummary());
        lblLastBot.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 11));
        lblLastBot.setTextFill(Color.valueOf("#94A3B8"));
        lblLastBot.setWrapText(true);

        scoreCard.getChildren().addAll(scoreHeader, scoreTiles, lblLastBot);

        // 2. AI Coach Card
        VBox coachCard = createCoachCard();

        // 3. Move History Card
        VBox historyCard = new VBox(8);
        historyCard.setPadding(new Insets(12));
        historyCard.setStyle("-fx-background-color: #0F172A; -fx-background-radius: 12; -fx-border-color: #334155; -fx-border-radius: 12;");

        Label lblHistTitle = new Label("MOVE HISTORY");
        lblHistTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblHistTitle.setTextFill(Color.valueOf("#94A3B8"));

        VBox logLines = new VBox(4);
        List<String> history = controller.getMoveHistory();
        if (history.isEmpty()) {
            Label emptyLbl = new Label("ยังไม่มีประวัติการเดิน");
            emptyLbl.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 11));
            emptyLbl.setTextFill(Color.valueOf("#64748B"));
            logLines.getChildren().add(emptyLbl);
        } else {
            for (String line : history) {
                Label l = new Label(line);
                l.setFont(Font.font("Consolas", FontWeight.NORMAL, 11));
                l.setTextFill(Color.valueOf(line.contains("You:") ? "#A7F3D0" : "#FDBA74"));
                logLines.getChildren().add(l);
            }
        }

        ScrollPane logScroll = new ScrollPane(logLines);
        logScroll.setFitToWidth(true);
        logScroll.setPrefHeight(135);
        logScroll.setStyle("-fx-background: #0F172A; -fx-background-color: #0F172A; -fx-border-color: transparent;");

        historyCard.getChildren().addAll(lblHistTitle, logScroll);

        content.getChildren().addAll(scoreCard, coachCard, historyCard);

        ScrollPane panelScroll = new ScrollPane(content);
        panelScroll.setFitToWidth(true);
        panelScroll.setStyle("-fx-background: #1E293B; -fx-background-color: #1E293B; -fx-border-color: transparent;");
        VBox.setVgrow(panelScroll, Priority.ALWAYS);

        rightPanelContainer.getChildren().add(panelScroll);
    }

    private VBox createCoachCard() {
        VBox card = new VBox(10);
        card.setPadding(new Insets(14));
        card.setStyle("-fx-background-color: #0F172A; -fx-background-radius: 12; -fx-border-color: #334155; -fx-border-radius: 12;");

        HBox header = new HBox(8);
        header.setAlignment(Pos.CENTER_LEFT);
        Label lblTitle = new Label("AI COACH ANALYSIS");
        lblTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblTitle.setTextFill(Color.valueOf("#38BDF8"));

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        Label lblMl = createBadge(controller.isMlModelLoaded() ? "LightGBM Ready" : "Heuristic Eval",
                "#94A3B8", "#1E293B");
        header.getChildren().addAll(lblTitle, sp, lblMl);
        card.getChildren().add(header);

        if (!controller.isCoachEnabled()) {
            Label lblOff = new Label("โหมดโค้ชถูกปิดอยู่ (Tournament Mode)\nกดปุ่ม \"AI Coach: OFF\" ด้านบนเพื่อเปิดคำแนะนำได้ตลอดเวลา");
            lblOff.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 12));
            lblOff.setTextFill(Color.valueOf("#64748B"));
            lblOff.setWrapText(true);
            card.getChildren().add(lblOff);
            return card;
        }

        if (isCoachAnalyzing) {
            Label lblWait = new Label("กำลังวิเคราะห์ตาเดินของคุณเทียบกับ AI...");
            lblWait.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
            lblWait.setTextFill(Color.valueOf("#38BDF8"));
            card.getChildren().add(lblWait);
            return card;
        }

        MoveCoach.CoachReport report = controller.getLastCoachReport();
        if (report == null) {
            Label lblReady = new Label("ลงสมการ เปลี่ยนเบี้ย หรือผ่านตาแรกได้เลย — โค้ชจะประเมินเกรด, โอกาสชนะที่เปลี่ยน และชี้ท่าที่ดีที่สุดให้ทุกเทิร์น");
            lblReady.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 12));
            lblReady.setTextFill(Color.valueOf("#94A3B8"));
            lblReady.setWrapText(true);
            card.getChildren().add(lblReady);
            return card;
        }

        // Grade Banner + Win% Delta
        HBox gradeRow = new HBox(8);
        gradeRow.setAlignment(Pos.CENTER_LEFT);
        Label lblGrade = createBadge(report.grade.label, report.grade.colorHex, report.grade.bgHex);
        lblGrade.setFont(Font.font("Segoe UI", FontWeight.EXTRA_BOLD, 12));

        String deltaStr = String.format("%+.1f%% Win%%", report.winProbDeltaPct);
        String deltaColor = (report.winProbDeltaPct >= -1.5) ? "#34D399"
                : (report.winProbDeltaPct >= -7.0 ? "#FBBF24" : "#F87171");
        Label lblDelta = new Label(deltaStr);
        lblDelta.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
        lblDelta.setTextFill(Color.valueOf(deltaColor));

        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);
        gradeRow.getChildren().addAll(lblGrade, sp2, lblDelta);

        // Your Move vs AI Best Box
        VBox cmpBox = new VBox(5);
        cmpBox.setPadding(new Insets(10));
        cmpBox.setStyle("-fx-background-color: #1E293B; -fx-background-radius: 8;");

        Label lblYou = new Label("You : " + report.playerSummary);
        lblYou.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
        lblYou.setTextFill(Color.valueOf("#F8FAFC"));

        Label lblBest = new Label("AI  : " + report.bestSummary);
        lblBest.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
        lblBest.setTextFill(Color.valueOf("#38BDF8"));

        cmpBox.getChildren().addAll(lblYou, lblBest);

        // Coaching Reasons
        VBox reasonsBox = new VBox(6);
        for (String r : report.reasons) {
            Label lblR = new Label("• " + r);
            lblR.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 12));
            lblR.setTextFill(Color.valueOf("#CBD5E1"));
            lblR.setWrapText(true);
            reasonsBox.getChildren().add(lblR);
        }

        card.getChildren().addAll(gradeRow, cmpBox, reasonsBox);

        // ปุ่มเปิด/ปิด Highlight ท่า AI บนกระดาน
        if (!report.bestMoveGhosts.isEmpty()) {
            Button btnShowBest = createStyledButton(
                    showBestMoveOverlay ? "✕ Hide AI Move Overlay" : "👁 Show AI Best Move on Board",
                    showBestMoveOverlay ? "#0284C7" : "#1E293B",
                    "#38BDF8", 11
            );
            btnShowBest.setMaxWidth(Double.MAX_VALUE);
            btnShowBest.setStyle(btnShowBest.getStyle() + " -fx-border-color: #38BDF8; -fx-border-radius: 6;");
            btnShowBest.setDisable(isBotThinking);
            btnShowBest.setOnAction(e -> {
                showBestMoveOverlay = !showBestMoveOverlay;
                refreshBoardUI();
                refreshRightPanelUI();
            });
            card.getChildren().add(btnShowBest);
        }

        return card;
    }

    // =========================================================================
    // ACTION HANDLERS & BACKGROUND AI PIPELINE (No UI Freeze)
    // =========================================================================
    private void handleSubmitAction() {
        if (controller.getCurrentTurnPlacements().isEmpty()) {
            showWarningAlert("No Tiles Placed", "กรุณาวางเบี้ยลงบนกระดานก่อนกด Submit");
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
                    "สมการไม่ถูกต้องตามหลักคณิตศาสตร์หรือผิดกติกาการวางเบี้ย กรุณาตรวจสอบอีกครั้ง");
        }
    }

    private void handleSwapAction() {
        int bagRem = controller.getRemainingTilesCount();

        if (!isSwapping) {
            if (!controller.canSwap()) {
                showWarningAlert("Cannot Exchange Tiles",
                        "ไม่สามารถเปลี่ยนเบี้ยได้ เนื่องจากเบี้ยในถุงเหลือน้อยกว่า "
                                + GameController.MIN_BAG_TO_SWAP + " ตัว (ปัจจุบันเหลือ " + bagRem + " ตัว)");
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
                        "คุณเลือกเปลี่ยน " + selectedTilesToSwap.size()
                                + " ตัว แต่ในถุงเหลือเพียง " + bagRem
                                + " ตัว (เลือกได้สูงสุด " + maxAllowed + " ตัว)");
                return;
            }

            boolean swapped = controller.swapTiles(selectedTilesToSwap);
            if (swapped) {
                isSwapping = false;
                selectedTilesToSwap.clear();
                onPlayerTurnCompleted();
            } else {
                showWarningAlert("Cannot Exchange Tiles", "ไม่สามารถเปลี่ยนเบี้ยในตานี้ได้");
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
                // ขั้นตอน 1: โค้ชวิเคราะห์ตาผู้เล่นบนกระดานจำลอง
                if (runCoach) {
                    MoveCoach.CoachReport report = controller.analyzeSnapshot(snap);
                    Platform.runLater(() -> {
                        if (sessionCounter.get() != mySession) return;
                        controller.setLastCoachReport(report);
                        isCoachAnalyzing = false;
                        refreshRightPanelUI();
                    });
                }

                // ขั้นตอน 2: บอทคิดและเดินตาของตัวเอง (ไม่บล็อกหน้าจอ)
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
            String bgColor = "#FEF3C7";
            String borderColor = "#D97706";
            String borderWidth = "1.5";

            if (isSelectedInRack) {
                borderColor = "#10B981";
                borderWidth = "2.5";
            } else if (isSelectedOnBoard) {
                borderColor = "#C084FC";
                borderWidth = "2.5";
            } else if (isNewlyPlaced) {
                bgColor = "#DBEAFE";
                borderColor = "#3B82F6";
                borderWidth = "2.5";
            } else if (isLastBotTile) {
                bgColor = "#FFEDD5";
                borderColor = "#F97316";
                borderWidth = "2.5";
            }

            cell.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: 6; " +
                    "-fx-border-color: " + borderColor + "; -fx-border-radius: 6; -fx-border-width: " + borderWidth + ";");

            boolean hasChosen = (tile.getChosenValue() != null);
            String displayText = hasChosen ? tile.getChosenValue() : tile.getFaceValue();

            Label label = new Label(displayText);
            label.setFont(Font.font("Segoe UI", FontWeight.EXTRA_BOLD, displayText.length() >= 3 ? 11 : 14));
            label.setTextFill(Color.valueOf(hasChosen ? "#DC2626" : "#451A03"));
            cell.getChildren().add(label);

            Label scoreLabel = new Label(String.valueOf(tile.getScore()));
            scoreLabel.setFont(Font.font("Segoe UI", FontWeight.BOLD, 8));
            scoreLabel.setTextFill(Color.valueOf("#78350F"));
            StackPane.setAlignment(scoreLabel, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(scoreLabel, new Insets(0, 2.5, 1, 0));
            cell.getChildren().add(scoreLabel);

        } else {
            String bgColor = "#334155";
            String text = "";
            String textColor = "#CBD5E1";

            switch (type) {
                case START:            bgColor = "#6366F1"; text = "★";  textColor = "#FFFFFF"; break;
                case TRIPLE_EQUATIONS: bgColor = "#DC2626"; text = "3E"; textColor = "#FEE2E2"; break;
                case DOUBLE_EQUATIONS: bgColor = "#D97706"; text = "2E"; textColor = "#FEF3C7"; break;
                case TRIPLE_PIECE:     bgColor = "#2563EB"; text = "3P"; textColor = "#DBEAFE"; break;
                case DOUBLE_PIECE:     bgColor = "#0284C7"; text = "2P"; textColor = "#E0F2FE"; break;
                default: break;
            }

            cell.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: 5;");

            if (!text.isEmpty()) {
                Label label = new Label(text);
                label.setFont(Font.font("Segoe UI", FontWeight.BOLD, 10));
                label.setTextFill(Color.valueOf(textColor));
                cell.getChildren().add(label);
            }
        }

        // ซ้อน Ghost Badge แสดงตำแหน่งที่ AI แนะนำ
        if (ghost != null) {
            StackPane overlay = new StackPane();
            overlay.setStyle(
                    "-fx-background-color: rgba(6, 182, 212, 0.78); -fx-background-radius: 6; " +
                    "-fx-border-color: #67E8F9; -fx-border-radius: 6; -fx-border-width: 2.5;"
            );
            Label gLbl = new Label(ghost.displayValue);
            gLbl.setFont(Font.font("Segoe UI", FontWeight.EXTRA_BOLD, ghost.displayValue.length() >= 3 ? 10 : 14));
            gLbl.setTextFill(Color.valueOf(ghost.isBlank ? "#FEF08A" : "#FFFFFF"));
            overlay.getChildren().add(gLbl);
            cell.getChildren().add(overlay);
        }

        return cell;
    }

    private VBox createMiniScoreCard(String label, int score, boolean isActive, String accentHex) {
        VBox box = new VBox(2);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(10, 12, 10, 12));
        if (isActive) {
            box.setStyle("-fx-background-color: #1E293B; -fx-background-radius: 10; " +
                    "-fx-border-color: " + accentHex + "; -fx-border-radius: 10; -fx-border-width: 2;");
        } else {
            box.setStyle("-fx-background-color: #1E293B; -fx-background-radius: 10; " +
                    "-fx-border-color: #334155; -fx-border-radius: 10; -fx-border-width: 1; -fx-opacity: 0.75;");
        }

        Label lblName = new Label(label);
        lblName.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lblName.setTextFill(Color.valueOf(isActive ? accentHex : "#94A3B8"));

        Label lblScore = new Label(String.valueOf(score));
        lblScore.setFont(Font.font("Segoe UI", FontWeight.EXTRA_BOLD, 24));
        lblScore.setTextFill(Color.valueOf("#F8FAFC"));

        box.getChildren().addAll(lblName, lblScore);
        return box;
    }

    private Label createBadge(String text, String textHex, String bgHex) {
        Label lbl = new Label(text);
        lbl.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
        lbl.setTextFill(Color.valueOf(textHex));
        lbl.setStyle("-fx-background-color: " + bgHex + "; -fx-background-radius: 6; -fx-padding: 3 8;");
        return lbl;
    }

    private Button createStyledButton(String text, String bgColorHex, String textColorHex, int fontSize) {
        Button btn = new Button(text);
        btn.setFont(Font.font("Segoe UI", FontWeight.BOLD, fontSize));
        btn.setTextFill(Color.valueOf(textColorHex));
        btn.setStyle("-fx-background-color: " + bgColorHex + "; -fx-background-radius: 7; -fx-padding: 7 13;");
        btn.setCursor(Cursor.HAND);
        btn.setOnMouseEntered(e -> btn.setOpacity(0.86));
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
        int playerScore = controller.getPlayer().getScore();
        int botScore = controller.getBot().getScore();

        String resultMessage;
        if (playerScore > botScore) resultMessage = "Congratulations! You Win!";
        else if (botScore > playerScore) resultMessage = "Bot Wins! Better luck next time.";
        else resultMessage = "It's a Draw! Close match.";

        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Game Over");
        alert.setHeaderText(resultMessage);
        alert.setContentText(controller.getGameOverSummary()
                + "\n\nFinal Score -> Player: " + playerScore + " | Bot: " + botScore);
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}