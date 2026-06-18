package com.wachirawit.amath.ui;

import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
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

import java.util.List;

public class MainView extends Application {

    // เชื่อมต่อกับตัวควบคุมเกม (Controller)
    private GameController controller;

    // UI Components
    private BorderPane root;
    private GridPane gridPane;
    private HBox rackBox;

    // สถานะการเลือกเบี้ยบนหน้าจอ
    private Integer selectedRackIndex = null;
    private Integer selectedBoardRow = null;
    private Integer selectedBoardCol = null;

    @Override
    public void start(Stage primaryStage) {
        // สร้าง Controller เพื่อให้ระบบสุ่มเบี้ย จัดบอร์ด และเตรียมผู้เล่น
        controller = new GameController();

        // จัด Layout หน้าจอ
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
        // อัปเดตแผงข้อมูลด้านขวาเสมอ (เพื่อให้เลขเบี้ยคงเหลือ/คะแนนอัปเดต)
        root.setRight(createRightPanel());
    }

    // --- ส่วนการจัดการกระดาน ---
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
                    if (tile == null) {
                        if (selectedRackIndex != null) {
                            controller.placeTileFromRack(row, col, selectedRackIndex);
                            clearSelection();
                        } else if (selectedBoardRow != null && selectedBoardCol != null) {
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
                    if (e.getDragboard().hasString() && e.getDragboard().getString().startsWith("RACK:")) {
                        e.acceptTransferModes(TransferMode.MOVE);
                    }
                    e.consume();
                });

                cell.setOnDragDropped(e -> {
                    Dragboard db = e.getDragboard();
                    if (db.hasString() && db.getString().startsWith("RACK:")) {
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

    // --- ส่วนการจัดการ Rack (เบี้ยในมือ) ---
    private void refreshRackUI() {
        rackBox.getChildren().clear();
        List<Tile> rack = controller.getPlayer().getRack();

        for (int i = 0; i < rack.size(); i++) {
            final int index = i;
            Tile tile = rack.get(i);
            boolean isSelected = (selectedRackIndex != null && selectedRackIndex == index);

            StackPane tileUI = createCellUI(CellType.NORMAL, tile, isSelected, false, false);

            tileUI.setOnMouseClicked(e -> {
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
                refreshUI();
                e.consume();
            });

            tileUI.setOnDragDetected(e -> {
                clearSelection();
                Dragboard db = tileUI.startDragAndDrop(TransferMode.MOVE);
                ClipboardContent content = new ClipboardContent();
                content.putString("RACK:" + index);
                db.setContent(content);
                e.consume();
            });

            tileUI.setOnDragOver(e -> {
                if (e.getDragboard().hasString() && e.getDragboard().getString().startsWith("RACK:")) {
                    e.acceptTransferModes(TransferMode.MOVE);
                }
                e.consume();
            });

            tileUI.setOnDragDropped(e -> {
                Dragboard db = e.getDragboard();
                if (db.hasString() && db.getString().startsWith("RACK:")) {
                    int fromIdx = Integer.parseInt(db.getString().split(":")[1]);
                    controller.insertTileInRack(fromIdx, index);
                    clearSelection();
                    refreshUI();
                    e.setDropCompleted(true);
                }
                e.consume();
            });

            tileUI.setOnMouseEntered(e -> tileUI.setTranslateY(-5));
            tileUI.setOnMouseExited(e -> tileUI.setTranslateY(0));

            rackBox.getChildren().add(tileUI);
        }
    }

    // --- แผงควบคุมด้านล่าง (Rack) ---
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
            if (selectedBoardRow != null && selectedBoardCol != null) {
                controller.pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                clearSelection();
                refreshUI();
            }
        });

        bottomPanel.getChildren().add(rackBox);
        return bottomPanel;
    }

    // --- แผงควบคุมด้านขวา (Right Panel) ---
    private VBox createRightPanel() {
        VBox rightPanel = new VBox(20);
        rightPanel.setPadding(new Insets(20));
        rightPanel.setPrefWidth(340);
        rightPanel.setStyle("-fx-background-color: #F8FAFC; -fx-border-color: #E2E8F0; -fx-border-width: 0 0 0 1;");

        // 1. Score Board (ดึงค่าจาก Controller)
        VBox scoreBoard = new VBox(12);
        HBox botBox = createScoreRow("BO", controller.getBot().getName(), String.valueOf(controller.getBot().getScore()), false);
        HBox playerBox = createScoreRow("PL", controller.getPlayer().getName(), String.valueOf(controller.getPlayer().getScore()), true);
        scoreBoard.getChildren().addAll(botBox, playerBox);

        HBox systemBtnBox = new HBox(10);
        systemBtnBox.setAlignment(Pos.CENTER);
        Button btnExit = createStyledButton("ออกจากเกม", "#CBD5E1", "#334155", 12);
        Button btnReset = createStyledButton("เริ่มเกมใหม่", "#38BDF8", "#FFFFFF", 12);
        systemBtnBox.getChildren().addAll(btnExit, btnReset);

        // 2. Game Status (ดึงจำนวนเบี้ยจาก Controller)
        VBox statusBox = new VBox(8);
        statusBox.setPadding(new Insets(15));
        statusBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; -fx-border-color: #E2E8F0; -fx-border-radius: 10;");

        Label lblTitle = new Label("สถานะเกม: เริ่มเกมแล้ว! ตาของคุณ");
        lblTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 14));
        lblTitle.setTextFill(Color.valueOf("#0F172A"));

        Label lblDetail = new Label("ตาปัจจุบัน: คุณ  ระดับ Bot: ระดับ 3 (Hard)\nถุงเบี้ยคงเหลือ: " + controller.getRemainingTilesCount());
        lblDetail.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 12));
        lblDetail.setTextFill(Color.valueOf("#64748B"));

        statusBox.getChildren().addAll(lblTitle, lblDetail);

        // 3. Action Panel
        VBox actionBox = new VBox(12);
        actionBox.setPadding(new Insets(15));
        actionBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; -fx-border-color: #E2E8F0; -fx-border-radius: 10;");

        Label lblActionTitle = new Label("การกระทำของฉัน");
        lblActionTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 13));
        lblActionTitle.setTextFill(Color.valueOf("#0F172A"));

        Button btnBigPass = createStyledButton("➔  ผ่านตา", "#E2E8F0", "#334155", 14);
        btnBigPass.setMaxWidth(Double.MAX_VALUE);

        HBox subActionBtnBox = new HBox(8);
        subActionBtnBox.setAlignment(Pos.CENTER);

        Button btnSwap = createStyledButton("⇄ เปลี่ยน", "#FDE047", "#422006", 12);
        Button btnShuffle = createStyledButton("⇋ สับเรียง", "#94A3B8", "#FFFFFF", 12);
        Button btnRecall = createStyledButton("↓ ดึงกลับ", "#EF4444", "#FFFFFF", 12);

        btnRecall.setOnAction(e -> {
            controller.recallAllTiles();
            clearSelection();
            refreshUI();
        });

        subActionBtnBox.getChildren().addAll(btnSwap, btnShuffle, btnRecall);

        Button btnSubmit = createStyledButton("✓ ยืนยันสมการ (Submit)", "#22C55E", "#FFFFFF", 14);
        btnSubmit.setMaxWidth(Double.MAX_VALUE);

        // เพิ่ม Action ให้ปุ่ม Submit เพื่อเรียก Validator เช็กสมการ
        btnSubmit.setOnAction(e -> {
            if (controller.isCurrentMoveValid()) {
                // 1. คำนวณคะแนนจากการวางเบี้ยในเทิร์นนี้
                int turnScore = ScoreCalculator.calculateScore(controller.getCurrentTurnPlacements(), controller.getBoard());

                // 2. บวกคะแนนให้ผู้เล่น
                controller.getPlayer().addScore(turnScore);

                // 3. จบเทิร์น: เคลียร์ List เบี้ยที่วางชั่วคราวทิ้ง (ล็อคกระดาน)
                controller.getCurrentTurnPlacements().clear();

                // 4. จั่วเบี้ยใหม่ให้เต็ม (ถ้าเบี้ยในถุงยังมี)
                controller.getPlayer().drawTiles(controller.getTilePool()); // ตรงนี้คุณอาจต้องใช้ TilePool ตัวเดิมจาก Controller

                // 5. อัปเดตหน้าจอ
                System.out.println("✅ สมการถูกต้อง! ได้รับ " + turnScore + " คะแนน");
                clearSelection();
                refreshUI();
            } else {
                // ทำ Alert หรือ Label โชว์บอกผู้เล่นว่า "สมการไม่ถูกต้อง"
                System.out.println("❌ สมการผิดพลาด!");
            }
        });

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

    public static void main(String[] args) {
        launch(args);
    }
}