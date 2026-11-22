package com.wachirawit.amath.ui;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.Cursor;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;

public class MainView extends Application {

    private GameController controller;
    private BorderPane root;
    private GridPane gridPane;
    private HBox rackBox;

    private Integer selectedRackIndex = null;
    private Integer selectedBoardRow = null;
    private Integer selectedBoardCol = null;

    // Variables to manage tile exchange (swap) state
    private boolean isSwapping = false;
    private List<Integer> selectedTilesToSwap = new ArrayList<>();

    @Override
    public void start(Stage primaryStage) {
        controller = new GameController();

        root = new BorderPane();
        root.setStyle("-fx-background-color: #F8FAFC;");

        gridPane = new GridPane();
        gridPane.setPadding(new Insets(15));
        gridPane.setHgap(2);
        gridPane.setVgap(2);
        gridPane.setAlignment(Pos.CENTER);

        ScrollPane scrollPane = new ScrollPane(gridPane);
        scrollPane.setFitToWidth(true);
        scrollPane.setFitToHeight(true);
        scrollPane.setStyle("-fx-background: #F8FAFC; -fx-border-color: transparent;");

        root.setCenter(scrollPane);
        root.setBottom(createBottomPanel());

        refreshUI();

        Scene scene = new Scene(root, 1100, 850);
        primaryStage.setTitle("A-Math: Minimalist Edition");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void refreshUI() {
        refreshBoardUI();
        refreshRackUI();
        root.setRight(createRightPanel());
    }

    private void refreshBoardUI() {
        gridPane.getChildren().clear();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                final int row = r;
                final int col = c;
                CellType type = controller.getBoard().getCellType(r, c);
                Tile tile = controller.getBoard().getTileAt(r, c);

                boolean isPlacedThisTurn = controller.isTilePlacedThisTurn(row, col);
                boolean isSelectedOnBoard = (selectedBoardRow != null && selectedBoardRow == row && selectedBoardCol != null && selectedBoardCol == col);

                StackPane cell = createCellUI(type, tile, false, isPlacedThisTurn, isSelectedOnBoard);

                cell.setOnMouseClicked(e -> {
                    if (!controller.isPlayerTurn() || isSwapping) return;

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

                cell.setOnDragDropped(e -> {
                    Dragboard db = e.getDragboard();
                    if (controller.isPlayerTurn() && !isSwapping && db.hasString() && db.getString().startsWith("RACK:")) {
                        int rackIdx = Integer.parseInt(db.getString().split(":")[1]);
                        controller.placeTileFromRack(row, col, rackIdx);
                        clearSelection();
                        refreshUI();
                        e.setDropCompleted(true);
                    }
                    e.consume();
                });

                gridPane.add(cell, c, r);
            }
        }
    }

    private void refreshRackUI() {
        rackBox.getChildren().clear();
        List<Tile> rack = controller.getPlayer().getRack();

        for (int i = 0; i < rack.size(); i++) {
            final int index = i;
            Tile tile = rack.get(i);
            boolean isSelected = (selectedRackIndex != null && selectedRackIndex == index);

            StackPane tileUI = createCellUI(CellType.NORMAL, tile, isSelected, false, false);

            tileUI.setOnMouseClicked(e -> {
                if (!controller.isPlayerTurn()) return;

                if (!isSwapping) {
                    // Normal mode
                    if (selectedBoardRow != null && selectedBoardCol != null) {
                        controller.pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                        clearSelection();
                    } else if (selectedRackIndex != null) {
                        if (selectedRackIndex == index) {
                            clearSelection();
                        } else {
                            controller.insertTileInRack(selectedRackIndex, index);
                            clearSelection();
                        }
                    } else {
                        selectedRackIndex = index;
                        selectedBoardRow = null;
                    }
                } else {
                    // Exchange mode
                    if (selectedTilesToSwap.contains(index)) {
                        selectedTilesToSwap.remove(Integer.valueOf(index));
                    } else {
                        selectedTilesToSwap.add(index);
                    }
                }
                refreshUI();
                e.consume();
            });

            if (isSwapping && selectedTilesToSwap.contains(index)) {
                tileUI.setStyle("-fx-background-color: #FEF08A; -fx-background-radius: 6; " +
                        "-fx-border-color: #EF4444; -fx-border-radius: 6; -fx-border-width: 3;");
            }

            tileUI.setOnDragDetected(e -> {
                if (!controller.isPlayerTurn() || isSwapping) return;
                clearSelection();
                Dragboard db = tileUI.startDragAndDrop(TransferMode.MOVE);
                ClipboardContent content = new ClipboardContent();
                content.putString("RACK:" + index);
                db.setContent(content);
                e.consume();
            });

            tileUI.setOnDragOver(e -> {
                if (controller.isPlayerTurn() && !isSwapping && e.getDragboard().hasString() && e.getDragboard().getString().startsWith("RACK:")) {
                    e.acceptTransferModes(TransferMode.MOVE);
                }
                e.consume();
            });

            tileUI.setOnDragDropped(e -> {
                Dragboard db = e.getDragboard();
                if (controller.isPlayerTurn() && !isSwapping && db.hasString() && db.getString().startsWith("RACK:")) {
                    int fromIdx = Integer.parseInt(db.getString().split(":")[1]);
                    controller.insertTileInRack(fromIdx, index);
                    clearSelection();
                    refreshUI();
                    e.setDropCompleted(true);
                }
                e.consume();
            });

            if (controller.isPlayerTurn() && !isSwapping) {
                tileUI.setOnMouseEntered(e -> tileUI.setTranslateY(-5));
                tileUI.setOnMouseExited(e -> tileUI.setTranslateY(0));
            }

            rackBox.getChildren().add(tileUI);
        }
    }

    private VBox createBottomPanel() {
        VBox bottomPanel = new VBox(15);
        bottomPanel.setAlignment(Pos.CENTER);
        bottomPanel.setPadding(new Insets(15, 20, 30, 20));
        bottomPanel.setStyle("-fx-background-color: transparent;");

        rackBox = new HBox(8);
        rackBox.setAlignment(Pos.CENTER);
        rackBox.setStyle("-fx-background-color: #D6D3D1; -fx-padding: 15; -fx-background-radius: 10;");
        rackBox.setMinHeight(65);
        rackBox.setMaxWidth(600);

        rackBox.setOnMouseClicked(e -> {
            if (controller.isPlayerTurn() && !isSwapping && selectedBoardRow != null && selectedBoardCol != null) {
                controller.pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                clearSelection();
                refreshUI();
            }
        });

        bottomPanel.getChildren().add(rackBox);
        return bottomPanel;
    }

    private VBox createRightPanel() {
        VBox rightPanel = new VBox(20);
        rightPanel.setPadding(new Insets(20));
        rightPanel.setPrefWidth(340);
        rightPanel.setStyle("-fx-background-color: #F8FAFC; -fx-border-color: #E2E8F0; -fx-border-width: 0 0 0 1;");

        VBox scoreBoard = new VBox(12);
        HBox botBox = createScoreRow("BO", controller.getBot().getName(), String.valueOf(controller.getBot().getScore()), !controller.isPlayerTurn());
        HBox playerBox = createScoreRow("PL", controller.getPlayer().getName(), String.valueOf(controller.getPlayer().getScore()), controller.isPlayerTurn());
        scoreBoard.getChildren().addAll(botBox, playerBox);

        HBox systemBtnBox = new HBox(10);
        systemBtnBox.setAlignment(Pos.CENTER);
        Button btnExit = createStyledButton("Exit", "#CBD5E1", "#334155", 12);
        Button btnReset = createStyledButton("New Game", "#38BDF8", "#FFFFFF", 12);
        systemBtnBox.getChildren().addAll(btnExit, btnReset);

        VBox statusBox = new VBox(8);
        statusBox.setPadding(new Insets(15));
        statusBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; -fx-border-color: #E2E8F0; -fx-border-radius: 10;");

        String statusTitle = controller.isPlayerTurn() ? "Game State: Player Turn" : "Game State: Bot Turn";
        Label lblTitle = new Label(statusTitle);
        lblTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 14));
        lblTitle.setTextFill(Color.valueOf(controller.isPlayerTurn() ? "#22C55E" : "#EF4444"));

        String currentTurnText = controller.isPlayerTurn() ? "Player" : "Bot";
        Label lblDetail = new Label("Current Turn: " + currentTurnText + " | Hard Bot\nTiles remaining: " + controller.getRemainingTilesCount());
        lblDetail.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 12));
        lblDetail.setTextFill(Color.valueOf("#64748B"));

        statusBox.getChildren().addAll(lblTitle, lblDetail);

        VBox actionBox = new VBox(12);
        actionBox.setPadding(new Insets(15));
        actionBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; -fx-border-color: #E2E8F0; -fx-border-radius: 10;");

        Label lblActionTitle = new Label("Player Action");
        lblActionTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 13));
        lblActionTitle.setTextFill(Color.valueOf("#0F172A"));

        Button btnBigPass = createStyledButton("➔  Pass", "#E2E8F0", "#334155", 14);
        btnBigPass.setMaxWidth(Double.MAX_VALUE);

        btnBigPass.setOnAction(e -> {
            controller.passTurn();
            clearSelection();
            refreshUI();
            triggerBotTurn();
        });

        HBox subActionBtnBox = new HBox(8);
        subActionBtnBox.setAlignment(Pos.CENTER);

        // Toggle Exchange button between selection and confirmation modes
        Button btnSwap = createStyledButton(isSwapping ? "✓ Confirm" : "⇄ Exchange",
                isSwapping ? "#22C55E" : "#FDE047",
                isSwapping ? "#FFFFFF" : "#422006", 12);

        Button btnShuffle = createStyledButton("⇋ Shuffle", "#94A3B8", "#FFFFFF", 12);
        Button btnRecall = createStyledButton("↓ Recall", "#EF4444", "#FFFFFF", 12);

        btnSwap.setOnAction(e -> {
            if (!isSwapping) {
                isSwapping = true;
                selectedTilesToSwap.clear();
                controller.recallAllTiles();
                clearSelection();
                refreshUI();
            } else {
                if (!selectedTilesToSwap.isEmpty()) {
                    controller.swapTiles(selectedTilesToSwap);
                    isSwapping = false;
                    selectedTilesToSwap.clear();
                    refreshUI();
                    triggerBotTurn();
                } else {
                    isSwapping = false;
                    refreshUI();
                }
            }
        });

        btnShuffle.setOnAction(e -> {
            controller.shufflePlayerRack();
            clearSelection();
            refreshRackUI();
        });

        btnRecall.setOnAction(e -> {
            controller.recallAllTiles();
            clearSelection();
            refreshUI();
        });

        subActionBtnBox.getChildren().addAll(btnSwap, btnShuffle, btnRecall);

        Button btnSubmit = createStyledButton("✓ Submit Equation", "#22C55E", "#FFFFFF", 14);
        btnSubmit.setMaxWidth(Double.MAX_VALUE);

        // --- Submit logic: prompt for special tile values before validation ---
        btnSubmit.setOnAction(e -> {

            // 1. Check all tiles placed this turn
            for (GameController.PlacementRecord record : controller.getCurrentTurnPlacements()) {
                Tile tile = record.tile;
                String face = tile.getFaceValue();

                // Check if it is a special tile
                if (face.equals("+/-") || face.equals("x/÷") || face.equals("×/÷") || face.isEmpty()) {
                    List<String> choices = new ArrayList<>();

                    if (face.equals("+/-")) {
                        choices.add("+"); choices.add("-");
                    } else if (face.equals("x/÷") || face.equals("×/÷")) {
                        choices.add("x");
                        choices.add("÷");
                    } else { // Blank tile
                        for (int i = 0; i <= 20; i++) choices.add(String.valueOf(i)); // Numbers 0-20
                        choices.addAll(List.of("+", "-", "x", "÷", "=")); // Math operators
                    }

                    javafx.scene.control.ChoiceDialog<String> dialog = new javafx.scene.control.ChoiceDialog<>(choices.get(0), choices);
                    dialog.setTitle("Select Special Tile Value");
                    dialog.setHeaderText("Special tile detected in your equation");
                    dialog.setContentText("Choose the number or operator for this tile:");

                    dialog.showAndWait().ifPresent(choice -> {
                        tile.setChosenValue(choice);
                    });
                }
            }

            // 2. Validate the board once all special tile values are chosen
            if (EquationValidator.isValid(controller.getBoard())) {
                int turnScore = ScoreCalculator.calculateScore(controller.getCurrentTurnPlacements(), controller.getBoard());

                controller.getPlayer().addScore(turnScore);
                controller.getPlayer().drawTiles(controller.getTilePool());
                controller.getCurrentTurnPlacements().clear();

                controller.switchTurn();
                System.out.println("[OK] Valid equation! Earned +" + turnScore + " points.");

                clearSelection();
                refreshUI();

                if (controller.isGameOver()) {
                    showGameOverDialog();
                } else {
                    triggerBotTurn();
                }

            } else {
                System.out.println("[INVALID] Equation is invalid!");

                // Reset special tile values so they return to blank when rearranged or recalled
                for (GameController.PlacementRecord record : controller.getCurrentTurnPlacements()) {
                    record.tile.setChosenValue(null);
                }

                // Show invalid equation warning
                Alert alert = new Alert(Alert.AlertType.WARNING);
                alert.setTitle("Invalid Equation");
                alert.setHeaderText(null);
                alert.setContentText("Your equation is mathematically incorrect or violates placement rules. Please revise your move.");
                alert.showAndWait();
            }
        });

        // Disable other action buttons while swapping or during Bot's turn
        if (!controller.isPlayerTurn() || isSwapping) {
            btnBigPass.setDisable(true);
            btnShuffle.setDisable(true);
            btnRecall.setDisable(true);
            btnSubmit.setDisable(true);
            if (!controller.isPlayerTurn()) {
                btnSwap.setDisable(true);
            }
        }

        actionBox.getChildren().addAll(lblActionTitle, btnBigPass, subActionBtnBox, btnSubmit);
        rightPanel.getChildren().addAll(scoreBoard, systemBtnBox, statusBox, actionBox);
        return rightPanel;
    }

    private HBox createScoreRow(String avatarText, String name, String score, boolean isActive) {
        HBox row = new HBox(15);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(10, 15, 10, 15));

        if (isActive) {
            row.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; " +
                    "-fx-border-color: #3B82F6; -fx-border-radius: 10; -fx-border-width: 2; " +
                    "-fx-effect: dropshadow(three-pass-box, rgba(59, 130, 246, 0.2), 10, 0, 0, 0);");
        } else {
            row.setStyle("-fx-background-color: #F1F5F9; -fx-background-radius: 10; opacity: 0.7;");
        }

        StackPane avatar = new StackPane();
        avatar.setPrefSize(35, 35);
        avatar.setStyle("-fx-background-color: #94A3B8; -fx-background-radius: 20;");
        Label lblAv = new Label(avatarText);
        lblAv.setTextFill(Color.WHITE);
        lblAv.setFont(Font.font("Segoe UI", FontWeight.BOLD, 12));
        avatar.getChildren().add(lblAv);

        Label lblName = new Label(name);
        lblName.setTextFill(Color.valueOf("#1E293B"));
        lblName.setFont(Font.font("Segoe UI", FontWeight.BOLD, 14));

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label lblScore = new Label(score);
        lblScore.setTextFill(Color.valueOf("#0F172A"));
        lblScore.setFont(Font.font("Segoe UI", FontWeight.BOLD, 22));

        row.getChildren().addAll(avatar, lblName, spacer, lblScore);
        return row;
    }

    private void clearSelection() {
        selectedRackIndex = null;
        selectedBoardRow = null;
        selectedBoardCol = null;
    }

    private Button createStyledButton(String text, String bgColorHex, String textColorHex, int fontSize) {
        Button btn = new Button(text);
        btn.setFont(Font.font("Segoe UI", FontWeight.BOLD, fontSize));
        btn.setTextFill(Color.valueOf(textColorHex));
        btn.setStyle("-fx-background-color: " + bgColorHex + "; -fx-background-radius: 6; -fx-padding: 8 12;");
        btn.setCursor(Cursor.HAND);
        btn.setOnMouseEntered(e -> btn.setOpacity(0.85));
        btn.setOnMouseExited(e -> btn.setOpacity(1.0));
        return btn;
    }

    private StackPane createCellUI(CellType type, Tile tile, boolean isSelectedInRack, boolean isNewlyPlaced, boolean isSelectedOnBoard) {
        StackPane cell = new StackPane();
        cell.setPrefSize(38, 38);

        if (tile != null) {
            String borderColor = "#CA8A04";
            String borderWidth = "2";

            if (isSelectedInRack) {
                borderColor = "#22C55E";
                borderWidth = "3";
            } else if (isSelectedOnBoard) {
                borderColor = "#A855F7";
                borderWidth = "3";
            } else if (isNewlyPlaced) {
                borderColor = "#3B82F6";
            }

            cell.setStyle("-fx-background-color: #FEF08A; -fx-background-radius: 6; " +
                    "-fx-border-color: " + borderColor + "; -fx-border-radius: 6; -fx-border-width: " + borderWidth + ";");

            Label label = new Label(tile.getFaceValue());
            label.setFont(Font.font("Segoe UI", FontWeight.BOLD, 16));
            label.setTextFill(Color.valueOf("#422006"));
            cell.getChildren().add(label);

            Label scoreLabel = new Label(String.valueOf(tile.getScore()));
            scoreLabel.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 9));
            scoreLabel.setTextFill(Color.valueOf("#422006"));
            StackPane.setAlignment(scoreLabel, Pos.BOTTOM_RIGHT);
            StackPane.setMargin(scoreLabel, new Insets(0, 3, 1, 0));
            cell.getChildren().add(scoreLabel);

        } else {
            String bgColor = "#E2E8F0";
            String text = "";
            Color textColor = Color.valueOf("#334155");

            switch (type) {
                case START: bgColor = "#94A3B8"; text = "★"; textColor = Color.WHITE; break;
                case TRIPLE_EQUATIONS: bgColor = "#FCA5A5"; text = "3E"; break;
                case DOUBLE_EQUATIONS: bgColor = "#FDE047"; text = "2E"; break;
                case TRIPLE_PIECE: bgColor = "#93C5FD"; text = "3P"; break;
                case DOUBLE_PIECE: bgColor = "#FDBA74"; text = "2P"; break;
                default: break;
            }

            cell.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: 6;");

            if (!text.isEmpty()) {
                Label label = new Label(text);
                label.setFont(Font.font("Segoe UI", FontWeight.BOLD, 11));
                label.setTextFill(textColor);
                cell.getChildren().add(label);
            }
        }
        return cell;
    }

    private void showGameOverDialog() {
        int playerScore = controller.getPlayer().getScore();
        int botScore = controller.getBot().getScore();

        String resultMessage;
        if (playerScore > botScore) {
            resultMessage = "Congratulations! You Win!";
        } else if (botScore > playerScore) {
            resultMessage = "Bot Wins! Better luck next time.";
        } else {
            resultMessage = "It's a Draw! Close match.";
        }

        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Game Over");
        alert.setHeaderText(resultMessage);
        alert.setContentText("Your Score: " + playerScore + "\nBot Score: " + botScore);

        alert.showAndWait();
    }

    private void triggerBotTurn() {
        if (!controller.isPlayerTurn()) {
            PauseTransition pause = new PauseTransition(Duration.seconds(2));
            pause.setOnFinished(event -> {

                controller.executeBotTurn();
                refreshUI();

                System.out.println("-> Bot finished its turn. Your turn!");
            });
            pause.play();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}