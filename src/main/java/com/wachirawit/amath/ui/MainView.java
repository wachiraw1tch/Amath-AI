package com.wachirawit.amath.ui;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Stage;

public class MainView extends Application {

    private Board board;

    @Override
    public void start(Stage primaryStage) {
        board = new Board();
        GridPane gridPane = new GridPane();
        gridPane.setPadding(new Insets(20));
        gridPane.setHgap(0.5);
        gridPane.setVgap(0.5);
        gridPane.setAlignment(Pos.CENTER);


        gridPane.setStyle("-fx-background-color: #F8FAFC;");

        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                CellType type = board.getCellType(r, c);
                gridPane.add(createCell(type), c, r);
            }
        }

        Scene scene = new Scene(gridPane, 800, 800);
        primaryStage.setTitle("A-Math: Minimalist Edition");
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private StackPane createCell(CellType type) {
        StackPane cell = new StackPane();
        cell.setPrefSize(45, 45);

        String bgColor = "#E2E8F0";
        String text = "";
        Color textColor = Color.valueOf("#334155");

        switch (type) {
            case START:
                bgColor = "#94A3B8"; text = "★"; textColor = Color.WHITE; break;
            case TRIPLE_EQUATIONS:
                bgColor = "#FCA5A5"; text = "3E"; break;
            case DOUBLE_EQUATIONS:
                bgColor = "#FDE047"; text = "2E"; break;
            case TRIPLE_PIECE:
                bgColor = "#93C5FD"; text = "3P"; break;
            case DOUBLE_PIECE:
                bgColor = "#FDBA74"; text = "2P"; break;
            default: break;
        }

        cell.setStyle("-fx-background-color: " + bgColor + "; -fx-background-radius: 8;");

        if (!text.isEmpty()) {
            Label label = new Label(text);
            label.setFont(Font.font("Segoe UI", FontWeight.BOLD, 13));
            label.setTextFill(textColor);
            cell.getChildren().add(label);
        }
        return cell;
    }

    public static void main(String[] args) {
        launch(args);
    }
}