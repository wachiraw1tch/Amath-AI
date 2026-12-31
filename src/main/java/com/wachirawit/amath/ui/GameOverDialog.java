package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BotProfile;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Custom-styled Post-Game Summary modal replacing the plain Alert dialog:
 * - Result banner (Victory! / Defeat / Draw) themed with bot accent color + end reason
 * - Final score comparison card with spread and remaining-rack penalty breakdown
 * - Player performance stats from MoveCoach evaluations (turns, best moves, blunders, avg win loss)
 * - Actions: Rematch, New Opponent, Inspect Board
 */
public final class GameOverDialog {

    private static final String PANEL = "#F7F8F4";
    private static final String CARD_BG = "#FFFFFF";
    private static final String INK = "#18211C";
    private static final String MUTED = "#576159";
    private static final String RULE = "#C9CFC5";
    private static final String PLAYER = "#1F4FB2";
    private static final String DRAW_COLOR = "#455A64";

    public enum Action {
        REMATCH,
        NEW_OPPONENT,
        INSPECT_BOARD
    }

    private GameOverDialog() {
    }

    public static Action showAndWait(Window owner, GameController controller, String uiFont, String numFont) {
        final AtomicReference<Action> chosenAction = new AtomicReference<>(Action.INSPECT_BOARD);

        BotProfile profile = controller.getBotProfile();
        String botName = controller.getBot().getName();
        String botAccent = profile.getAccentHex();

        int playerScore = controller.getPlayer().getScore();
        int botScore = controller.getBot().getScore();
        int spread = playerScore - botScore;

        String bannerTitle;
        String bannerHex;
        if (playerScore > botScore) {
            bannerTitle = "Victory!";
            bannerHex = PLAYER;
        } else if (botScore > playerScore) {
            bannerTitle = "Defeat";
            bannerHex = botAccent;
        } else {
            bannerTitle = "Draw";
            bannerHex = DRAW_COLOR;
        }

        Stage dialog = new Stage();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.setResizable(false);
        dialog.setTitle("Match Summary — A-Math Studio");

        VBox root = new VBox(0);
        root.setStyle("-fx-background-color: " + PANEL + ";");

        // 1. Top Result Banner
        Label lblBanner = new Label(bannerTitle);
        lblBanner.setFont(Font.font(numFont, FontWeight.BOLD, 28));
        lblBanner.setTextFill(Color.WHITE);

        Label lblOppPill = new Label("vs " + botName + "  •  " + profile.getBadge());
        lblOppPill.setFont(Font.font(uiFont, FontWeight.BOLD, 11));
        lblOppPill.setTextFill(Color.WHITE);
        lblOppPill.setStyle("-fx-background-color: rgba(0,0,0,0.22); -fx-background-radius: 4; -fx-padding: 3 9;");

        HBox bannerTop = new HBox(10, lblBanner, lblOppPill);
        bannerTop.setAlignment(Pos.CENTER_LEFT);

        String reason = controller.getGameOverReason();
        if (reason == null || reason.isEmpty()) reason = "Match finished";
        Label lblReason = new Label(reason);
        lblReason.setFont(Font.font(uiFont, FontWeight.NORMAL, 13));
        lblReason.setTextFill(Color.valueOf("#F0F4F2"));

        VBox banner = new VBox(4, bannerTop, lblReason);
        banner.setPadding(new Insets(18, 22, 16, 22));
        banner.setStyle("-fx-background-color: " + bannerHex + ";");

        // Body Container
        VBox body = new VBox(14);
        body.setPadding(new Insets(18, 22, 20, 22));

        // 2. Final Score Comparison Card + Penalty Breakdown
        VBox playerCard = createScoreTile("You", playerScore, PLAYER, playerScore >= botScore, uiFont, numFont);
        VBox botCard = createScoreTile(botName, botScore, botAccent, botScore >= playerScore, uiFont, numFont);
        HBox.setHgrow(playerCard, Priority.ALWAYS);
        HBox.setHgrow(botCard, Priority.ALWAYS);

        String spreadText = (spread == 0) ? "EVEN" : String.format("%+d", spread);
        Label lblSpread = new Label(spreadText);
        lblSpread.setFont(Font.font(numFont, FontWeight.BOLD, 15));
        lblSpread.setTextFill(Color.valueOf(spread > 0 ? PLAYER : (spread < 0 ? botAccent : MUTED)));
        lblSpread.setStyle("-fx-background-color: " + PANEL + "; -fx-background-radius: 14; " +
                "-fx-border-color: " + RULE + "; -fx-border-radius: 14; -fx-padding: 5 11;");

        HBox scoreRow = new HBox(10, playerCard, lblSpread, botCard);
        scoreRow.setAlignment(Pos.CENTER);

        VBox breakdownBox = new VBox(4);
        breakdownBox.setPadding(new Insets(8, 10, 8, 10));
        breakdownBox.setStyle("-fx-background-color: " + PANEL + "; -fx-background-radius: 4;");
        breakdownBox.getChildren().addAll(
                createBreakdownLine("You", controller.getPlayerPrePenaltyScore(),
                        controller.getPlayerPenaltyApplied(), playerScore,
                        controller.getPlayerRemainingRackText(), uiFont),
                createBreakdownLine(botName, controller.getBotPrePenaltyScore(),
                        controller.getBotPenaltyApplied(), botScore,
                        controller.getBotRemainingRackText(), uiFont)
        );

        VBox scoreSection = new VBox(10, scoreRow, breakdownBox);
        scoreSection.setPadding(new Insets(12));
        scoreSection.setStyle("-fx-background-color: " + CARD_BG + "; -fx-background-radius: 6; -fx-border-color: " + RULE + "; -fx-border-radius: 6;");

        // 3. Player Performance Stats Card
        GameController.PerformanceStats perf = controller.computePlayerPerformanceStats();
        boolean hasCoachData = perf.analyzedTurns > 0;

        Label lblPerfHeader = new Label("YOUR PERFORMANCE");
        lblPerfHeader.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
        lblPerfHeader.setTextFill(Color.valueOf(MUTED));

        HBox statsRow = new HBox(8,
                createStatPill("Turns", String.valueOf(perf.turnsPlayed), INK, uiFont, numFont),
                createStatPill("Best Moves", hasCoachData ? String.valueOf(perf.bestMovesCount) : "—", "#1D6B45", uiFont, numFont),
                createStatPill("Blunders", hasCoachData ? String.valueOf(perf.blundersCount) : "—",
                        (hasCoachData && perf.blundersCount > 0) ? "#C62828" : INK, uiFont, numFont),
                createStatPill("Avg Win Loss", hasCoachData ? String.format("%.1f%%", perf.avgWinChanceLossPct) : "—",
                        PLAYER, uiFont, numFont)
        );
        statsRow.setAlignment(Pos.CENTER);

        VBox perfSection = new VBox(8, lblPerfHeader, statsRow);
        if (!hasCoachData) {
            Label lblHint = new Label("Enable Coach Mode in New Match to track Best Moves, Blunders, and Avg Win-Chance Loss.");
            lblHint.setFont(Font.font(uiFont, FontWeight.NORMAL, 11));
            lblHint.setTextFill(Color.valueOf(MUTED));
            lblHint.setWrapText(true);
            perfSection.getChildren().add(lblHint);
        }
        perfSection.setPadding(new Insets(12));
        perfSection.setStyle("-fx-background-color: " + CARD_BG + "; -fx-background-radius: 6; -fx-border-color: " + RULE + "; -fx-border-radius: 6;");

        // 4. Action Buttons
        Button btnRematch = createActionBtn("Rematch", botAccent, "#FFFFFF", true, uiFont);
        Button btnNewOpp = createActionBtn("New Opponent", PANEL, INK, false, uiFont);
        Button btnInspect = createActionBtn("Inspect Board", PANEL, INK, false, uiFont);

        btnRematch.setOnAction(e -> {
            chosenAction.set(Action.REMATCH);
            dialog.close();
        });
        btnNewOpp.setOnAction(e -> {
            chosenAction.set(Action.NEW_OPPONENT);
            dialog.close();
        });
        btnInspect.setOnAction(e -> {
            chosenAction.set(Action.INSPECT_BOARD);
            dialog.close();
        });

        HBox footer = new HBox(8, btnInspect, createHSpacer(), btnNewOpp, btnRematch);
        footer.setAlignment(Pos.CENTER_RIGHT);

        body.getChildren().addAll(scoreSection, perfSection, footer);
        root.getChildren().addAll(banner, body);

        Scene scene = new Scene(root, 490, hasCoachData ? 430 : 458);
        dialog.setScene(scene);
        dialog.showAndWait();

        return chosenAction.get();
    }

    private static VBox createScoreTile(String name, int finalScore, String accentHex, boolean winner,
                                        String uiFont, String numFont) {
        Label lblName = new Label(name);
        lblName.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
        lblName.setTextFill(Color.valueOf(accentHex));

        Label lblScore = new Label(String.valueOf(finalScore));
        lblScore.setFont(Font.font(numFont, FontWeight.BOLD, 34));
        lblScore.setTextFill(Color.valueOf(INK));

        VBox box = new VBox(2, lblName, lblScore);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(10, 12, 10, 12));
        box.setStyle(
                "-fx-background-color: " + (winner ? "#FAFBFA" : CARD_BG) + "; " +
                "-fx-background-radius: 5; " +
                "-fx-border-color: " + accentHex + "; " +
                "-fx-border-width: 0 0 3 0;"
        );
        return box;
    }

    private static Label createBreakdownLine(String side, int preScore, int penalty, int finalScore,
                                             String rackText, String uiFont) {
        String text;
        if (penalty > 0) {
            text = String.format("%s: %d - %d penalty = %d pts  (Left: %s)",
                    side, preScore, penalty, finalScore, rackText);
        } else {
            text = String.format("%s: %d pts  (No penalty • Left: %s)", side, finalScore, rackText);
        }
        Label lbl = new Label(text);
        lbl.setFont(Font.font(uiFont, FontWeight.NORMAL, 11));
        lbl.setTextFill(Color.valueOf(MUTED));
        lbl.setWrapText(true);
        return lbl;
    }

    private static VBox createStatPill(String label, String value, String valColorHex, String uiFont, String numFont) {
        Label lVal = new Label(value);
        lVal.setFont(Font.font(numFont, FontWeight.BOLD, 18));
        lVal.setTextFill(Color.valueOf(valColorHex));

        Label lTitle = new Label(label);
        lTitle.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
        lTitle.setTextFill(Color.valueOf(MUTED));

        VBox box = new VBox(2, lVal, lTitle);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(8, 6, 8, 6));
        box.setStyle("-fx-background-color: " + PANEL + "; -fx-background-radius: 5; -fx-border-color: " + RULE + "; -fx-border-radius: 5;");
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }

    private static Button createActionBtn(String text, String fillHex, String textHex, boolean primary, String uiFont) {
        Button btn = new Button(text);
        btn.setFont(Font.font(uiFont, FontWeight.BOLD, 13));
        btn.setTextFill(Color.valueOf(textHex));
        String border = primary ? fillHex : "#8E968C";
        btn.setStyle("-fx-background-color: " + fillHex + "; -fx-background-radius: 4; " +
                "-fx-border-color: " + border + "; -fx-border-radius: 4; -fx-padding: 8 15;");
        btn.setCursor(Cursor.HAND);
        btn.setOnMouseEntered(e -> btn.setOpacity(0.86));
        btn.setOnMouseExited(e -> btn.setOpacity(1.0));
        return btn;
    }

    private static Region createHSpacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }
}
