package com.wachirawit.amath.ui;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MainView extends Application {

    private Board board;
    private List<Tile> rack;

    // UI Components
    private GridPane gridPane;
    private HBox rackBox;

    // สถานะการเลือกเบี้ย (State Management)
    private Integer selectedRackIndex = null;
    private Integer selectedBoardRow = null;
    private Integer selectedBoardCol = null;

    private List<PlacementRecord> currentTurnPlacements = new ArrayList<>();

    private static class PlacementRecord {
        int row, col;
        Tile tile;
        PlacementRecord(int row, int col, Tile tile) {
            this.row = row;
            this.col = col;
            this.tile = tile;
        }
    }

    @Override
    public void start(Stage primaryStage) {
        board = new Board();


        //  จำลองเบี้ยในมือผู้เล่น
        rack = new ArrayList<>(Arrays.asList(
                new Tile(Tile.Type.NUMBER, "1", 1),
                new Tile(Tile.Type.NUMBER, "2", 1),
                new Tile(Tile.Type.OPERATOR, "x", 2),
                new Tile(Tile.Type.NUMBER, "3", 1),
                new Tile(Tile.Type.EQUALS, "=", 1),
                new Tile(Tile.Type.NUMBER, "6", 2),
                new Tile(Tile.Type.NUMBER, "7", 2),
                new Tile(Tile.Type.NUMBER, "8", 2)
        ));

        //  จัด Layout หน้าจอ (กลับมาใช้สไตล์สว่าง Minimalist)
        BorderPane root = new BorderPane();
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
        root.setRight(createRightPanel()); // โครงสร้างฝั่งขวาที่ปรับสีใหม่แล้ว

        refreshUI();

        // ขยายหน้าจอให้กว้างขึ้นเพื่อรองรับแผงขวา
        Scene scene = new Scene(root, 1100, 850);
        primaryStage.setTitle("A-Math: Minimalist Edition");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void refreshUI() {
        refreshBoardUI();
        refreshRackUI();
    }

    // --- ส่วนการจัดการกระดาน ---
    private void refreshBoardUI() {
        gridPane.getChildren().clear();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                final int row = r;
                final int col = c;
                CellType type = board.getCellType(r, c);
                Tile tile = board.getTileAt(r, c);

                boolean isPlacedThisTurn = isTilePlacedThisTurn(row, col);
                boolean isSelectedOnBoard = (selectedBoardRow != null && selectedBoardRow == row && selectedBoardCol != null && selectedBoardCol == col);

                StackPane cell = createCellUI(type, tile, false, isPlacedThisTurn, isSelectedOnBoard);

                cell.setOnMouseClicked(e -> {
                    if (tile == null) {
                        if (selectedRackIndex != null) {
                            placeTileFromRack(row, col, selectedRackIndex);
                        } else if (selectedBoardRow != null && selectedBoardCol != null) {
                            movePlacedTile(selectedBoardRow, selectedBoardCol, row, col);
                        }
                    } else if (isPlacedThisTurn) {
                        if (isSelectedOnBoard) {
                            clearSelection();
                        } else {
                            selectedBoardRow = row;
                            selectedBoardCol = col;
                            selectedRackIndex = null;
                        }
                        refreshUI();
                    }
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
                        placeTileFromRack(row, col, rackIdx);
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
        for (int i = 0; i < rack.size(); i++) {
            final int index = i;
            Tile tile = rack.get(i);
            boolean isSelected = (selectedRackIndex != null && selectedRackIndex == index);

            StackPane tileUI = createCellUI(CellType.NORMAL, tile, isSelected, false, false);

            tileUI.setOnMouseClicked(e -> {
                if (selectedBoardRow != null && selectedBoardCol != null) {
                    pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                } else if (selectedRackIndex != null) {
                    if (selectedRackIndex == index) {
                        clearSelection();
                    } else {
                        insertTileInRack(selectedRackIndex, index);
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
                    Tile fromTile = rack.get(fromIdx);
                    Tile toTile = rack.get(index);
                    rack.set(index, fromTile);
                    rack.set(fromIdx, toTile);
                    clearSelection();
                    refreshRackUI();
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
        // คืนสีกลับเป็นสีเทาออริจินัลของคุณ
        rackBox.setStyle("-fx-background-color: #D6D3D1; -fx-padding: 15; -fx-background-radius: 10;");
        rackBox.setMinHeight(65);
        rackBox.setMaxWidth(600);

        rackBox.setOnMouseClicked(e -> {
            if (selectedBoardRow != null && selectedBoardCol != null) {
                pullTileBackToRack(selectedBoardRow, selectedBoardCol);
                refreshUI();
            }
        });

        bottomPanel.getChildren().add(rackBox);
        return bottomPanel;
    }

    // --- แผงควบคุมด้านขวา (Right Panel) โทนสว่าง ---
    private VBox createRightPanel() {
        VBox rightPanel = new VBox(20);
        rightPanel.setPadding(new Insets(20));
        rightPanel.setPrefWidth(340);
        rightPanel.setStyle("-fx-background-color: #F8FAFC; -fx-border-color: #E2E8F0; -fx-border-width: 0 0 0 1;"); // เพิ่มเส้นคั่นบางๆ ทางซ้าย

        // 1. Score Board
        VBox scoreBoard = new VBox(12);
        HBox botBox = createScoreRow("BO", "Bot ", "0", false);
        HBox playerBox = createScoreRow("PL", "Player", "0", true);
        scoreBoard.getChildren().addAll(botBox, playerBox);

        HBox systemBtnBox = new HBox(10);
        systemBtnBox.setAlignment(Pos.CENTER);
        Button btnExit = createStyledButton("ออกจากเกม", "#CBD5E1", "#334155", 12); // ปุ่มสีเทาอ่อน ตัวหนังสือเทาเข้ม
        Button btnReset = createStyledButton("เริ่มเกมใหม่", "#38BDF8", "#FFFFFF", 12);
        systemBtnBox.getChildren().addAll(btnExit, btnReset);

        // 2. Game Status
        VBox statusBox = new VBox(8);
        statusBox.setPadding(new Insets(15));
        statusBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 10; -fx-border-color: #E2E8F0; -fx-border-radius: 10;");

        Label lblTitle = new Label("สถานะเกม: เริ่มเกมแล้ว! ตาของคุณ");
        lblTitle.setFont(Font.font("Segoe UI", FontWeight.BOLD, 14));
        lblTitle.setTextFill(Color.valueOf("#0F172A"));

        Label lblDetail = new Label("ตาปัจจุบัน: คุณ  ระดับ Bot: ระดับ 3 (Hard)\nถุงเบี้ยคงเหลือ: 84");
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

        btnRecall.setOnAction(e -> recallAllTiles());

        subActionBtnBox.getChildren().addAll(btnSwap, btnShuffle, btnRecall);

        Button btnSubmit = createStyledButton("✓ ยืนยันสมการ (Submit)", "#22C55E", "#FFFFFF", 14);
        btnSubmit.setMaxWidth(Double.MAX_VALUE);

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

    // --- Core Game Logic ---
    private void placeTileFromRack(int row, int col, int rackIdx) {
        if (rackIdx < 0 || rackIdx >= rack.size()) return;
        Tile tileToPlace = rack.get(rackIdx);
        board.placeTile(row, col, tileToPlace);
        currentTurnPlacements.add(new PlacementRecord(row, col, tileToPlace));
        rack.remove(rackIdx);
        clearSelection();
        refreshUI();
    }

    private void movePlacedTile(int fromRow, int fromCol, int toRow, int toCol) {
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == fromRow && record.col == fromCol) {
                Tile tile = board.getTileAt(fromRow, fromCol);
                board.placeTile(fromRow, fromCol, null);
                board.placeTile(toRow, toCol, tile);

                record.row = toRow;
                record.col = toCol;
                break;
            }
        }
        clearSelection();
        refreshUI();
    }

    private void insertTileInRack(int fromIdx, int toIdx) {
        Tile movingTile = rack.remove(fromIdx);
        rack.add(toIdx, movingTile);
        clearSelection();
    }

    private void pullTileBackToRack(int row, int col) {
        PlacementRecord toRemove = null;
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) {
                toRemove = record;
                break;
            }
        }
        if (toRemove != null) {
            board.placeTile(row, col, null);
            rack.add(toRemove.tile);
            currentTurnPlacements.remove(toRemove);
        }
        clearSelection();
    }

    private void recallAllTiles() {
        for (PlacementRecord record : currentTurnPlacements) {
            board.placeTile(record.row, record.col, null);
            rack.add(record.tile);
        }
        currentTurnPlacements.clear();
        clearSelection();
        refreshUI();
    }

    private boolean isTilePlacedThisTurn(int row, int col) {
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) return true;
        }
        return false;
    }

    private void clearSelection() {
        selectedRackIndex = null;
        selectedBoardRow = null;
        selectedBoardCol = null;
    }

    // --- การวาดและตกแต่งสไตล์ UI ---

    // แบบกำหนดสีพื้นหลังและสีตัวอักษรได้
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

    // คืนค่าการสร้างเบี้ยเป็นสไตล์ดั้งเดิมของคุณทั้งหมด
    private StackPane createCellUI(CellType type, Tile tile, boolean isSelectedInRack, boolean isNewlyPlaced, boolean isSelectedOnBoard) {
        StackPane cell = new StackPane();
        cell.setPrefSize(38, 38);

        if (tile != null) {
            String borderColor = "#CA8A04"; // ขอบทองปกติ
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