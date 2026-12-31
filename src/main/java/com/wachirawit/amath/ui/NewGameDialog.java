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

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Custom-styled modal dialog for starting a new match in A-Math Studio:
 * - 3 clickable Bot Cards (Abacus 1.0, Orca 1.0, Taipan 2.0) with active accent border highlight
 * - Match options: First Mover (You / Bot / Random) and Coach Mode (ON / OFF)
 */
public final class NewGameDialog {

    private static final String PANEL = "#F7F8F4";
    private static final String CARD_BG = "#FFFFFF";
    private static final String INK = "#18211C";
    private static final String MUTED = "#576159";
    private static final String RULE = "#C9CFC5";
    private static final String PLAYER = "#1F4FB2";

    public static class MatchConfig {
        public final BotProfile botProfile;
        public final GameController.FirstMover firstMover;
        public final boolean coachEnabled;

        public MatchConfig(BotProfile botProfile, GameController.FirstMover firstMover, boolean coachEnabled) {
            this.botProfile = botProfile;
            this.firstMover = firstMover;
            this.coachEnabled = coachEnabled;
        }
    }

    private NewGameDialog() {
    }

    public static Optional<MatchConfig> showAndWait(Window owner,
                                                    BotProfile initialProfile,
                                                    GameController.FirstMover initialFirstMover,
                                                    boolean initialCoachEnabled,
                                                    String uiFont,
                                                    String numFont) {
        final AtomicReference<BotProfile> selectedProfile = new AtomicReference<>(
                (initialProfile != null) ? initialProfile : BotProfile.TAIPAN
        );
        final AtomicReference<GameController.FirstMover> selectedFirstMover = new AtomicReference<>(
                (initialFirstMover != null) ? initialFirstMover : GameController.FirstMover.YOU
        );
        final AtomicReference<Boolean> selectedCoach = new AtomicReference<>(initialCoachEnabled);
        final AtomicReference<MatchConfig> result = new AtomicReference<>(null);

        Stage dialog = new Stage();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.setResizable(false);
        dialog.setTitle("New Match — A-Math Studio");

        VBox root = new VBox(16);
        root.setPadding(new Insets(20, 22, 20, 22));
        root.setStyle("-fx-background-color: " + PANEL + ";");

        // Header
        Label lblTitle = new Label("New Match");
        lblTitle.setFont(Font.font(numFont, FontWeight.BOLD, 22));
        lblTitle.setTextFill(Color.valueOf(INK));

        Label lblSub = new Label("Select an AI engine and configure match options.");
        lblSub.setFont(Font.font(uiFont, FontWeight.NORMAL, 12));
        lblSub.setTextFill(Color.valueOf(MUTED));

        VBox headerBox = new VBox(3, lblTitle, lblSub);

        // Bot Cards Section
        Label lblOppHeader = new Label("CHOOSE OPPONENT");
        lblOppHeader.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
        lblOppHeader.setTextFill(Color.valueOf(MUTED));

        Map<BotProfile, HBox> cardMap = new EnumMap<>(BotProfile.class);
        Map<BotProfile, Label> selectedTagMap = new EnumMap<>(BotProfile.class);
        VBox cardsBox = new VBox(9);

        Button btnStart = new Button("Start Match");
        btnStart.setFont(Font.font(uiFont, FontWeight.BOLD, 13));
        btnStart.setCursor(Cursor.HAND);

        Runnable refreshCardStyles = () -> {
            BotProfile active = selectedProfile.get();
            for (BotProfile p : BotProfile.values()) {
                boolean isSel = (p == active);
                HBox card = cardMap.get(p);
                Label selTag = selectedTagMap.get(p);
                if (card != null) {
                    card.setStyle(
                            "-fx-background-color: " + (isSel ? p.getSoftTintHex() : CARD_BG) + "; " +
                            "-fx-background-radius: 6; " +
                            "-fx-border-color: " + (isSel ? p.getAccentHex() : RULE) + "; " +
                            "-fx-border-radius: 6; " +
                            "-fx-border-width: " + (isSel ? "2;" : "1;")
                    );
                }
                if (selTag != null) {
                    selTag.setVisible(isSel);
                    selTag.setManaged(isSel);
                }
            }
            btnStart.setStyle(
                    "-fx-background-color: " + active.getAccentHex() + "; -fx-background-radius: 4; " +
                    "-fx-border-color: " + active.getAccentHex() + "; -fx-border-radius: 4; " +
                    "-fx-padding: 8 18; -fx-text-fill: #FFFFFF;"
            );
            btnStart.setText("Start Match vs " + active.getDisplayName());
        };

        for (BotProfile profile : new BotProfile[]{BotProfile.ABACUS, BotProfile.ORCA, BotProfile.TAIPAN}) {
            Region accentBar = new Region();
            accentBar.setMinWidth(5);
            accentBar.setPrefWidth(5);
            accentBar.setStyle("-fx-background-color: " + profile.getAccentHex() + "; -fx-background-radius: 3;");

            Label lblName = new Label(profile.getDisplayName());
            lblName.setFont(Font.font(numFont, FontWeight.BOLD, 15));
            lblName.setTextFill(Color.valueOf(INK));

            Label lblBadge = new Label(profile.getBadge());
            lblBadge.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
            lblBadge.setTextFill(Color.WHITE);
            lblBadge.setStyle("-fx-background-color: " + profile.getAccentHex() + "; -fx-background-radius: 4; -fx-padding: 2 7;");

            Region topSpacer = new Region();
            HBox.setHgrow(topSpacer, Priority.ALWAYS);

            Label lblSelected = new Label("SELECTED");
            lblSelected.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
            lblSelected.setTextFill(Color.valueOf(profile.getAccentHex()));
            selectedTagMap.put(profile, lblSelected);

            HBox titleRow = new HBox(8, lblName, lblBadge, topSpacer, lblSelected);
            titleRow.setAlignment(Pos.CENTER_LEFT);

            Label lblDesc = new Label(profile.getDescription());
            lblDesc.setFont(Font.font(uiFont, FontWeight.NORMAL, 12));
            lblDesc.setTextFill(Color.valueOf(MUTED));

            VBox cardText = new VBox(4, titleRow, lblDesc);
            HBox.setHgrow(cardText, Priority.ALWAYS);

            HBox card = new HBox(12, accentBar, cardText);
            card.setAlignment(Pos.CENTER_LEFT);
            card.setPadding(new Insets(11, 14, 11, 10));
            card.setCursor(Cursor.HAND);
            card.setOnMouseClicked(e -> {
                selectedProfile.set(profile);
                refreshCardStyles.run();
            });
            card.setOnMouseEntered(e -> {
                if (selectedProfile.get() != profile) {
                    card.setOpacity(0.92);
                }
            });
            card.setOnMouseExited(e -> card.setOpacity(1.0));

            cardMap.put(profile, card);
            cardsBox.getChildren().add(card);
        }

        // Divider
        Region divider = new Region();
        divider.setMinHeight(1);
        divider.setPrefHeight(1);
        divider.setStyle("-fx-background-color: " + RULE + ";");

        // Match Options Section
        Label lblOptHeader = new Label("MATCH OPTIONS");
        lblOptHeader.setFont(Font.font(uiFont, FontWeight.BOLD, 10));
        lblOptHeader.setTextFill(Color.valueOf(MUTED));

        // First Mover Segmented Control
        Label lblFirst = new Label("First Mover");
        lblFirst.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
        lblFirst.setTextFill(Color.valueOf(INK));
        lblFirst.setMinWidth(95);

        Map<GameController.FirstMover, Button> firstBtns = new EnumMap<>(GameController.FirstMover.class);
        HBox firstSegment = new HBox(6);
        firstSegment.setAlignment(Pos.CENTER_LEFT);

        Runnable refreshFirstButtons = () -> {
            GameController.FirstMover active = selectedFirstMover.get();
            for (GameController.FirstMover fm : GameController.FirstMover.values()) {
                Button b = firstBtns.get(fm);
                boolean isSel = (fm == active);
                b.setStyle(segmentStyle(isSel, PLAYER));
                b.setTextFill(Color.valueOf(isSel ? "#FFFFFF" : INK));
            }
        };

        for (GameController.FirstMover fm : GameController.FirstMover.values()) {
            Button b = new Button(fm.getLabel());
            b.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
            b.setMinWidth(74);
            b.setCursor(Cursor.HAND);
            b.setOnAction(e -> {
                selectedFirstMover.set(fm);
                refreshFirstButtons.run();
            });
            firstBtns.put(fm, b);
            firstSegment.getChildren().add(b);
        }

        HBox firstRow = new HBox(12, lblFirst, firstSegment);
        firstRow.setAlignment(Pos.CENTER_LEFT);

        // Coach Mode Segmented Control
        Label lblCoach = new Label("Coach Mode");
        lblCoach.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
        lblCoach.setTextFill(Color.valueOf(INK));
        lblCoach.setMinWidth(95);

        Button btnCoachOn = new Button("ON");
        Button btnCoachOff = new Button("OFF");
        btnCoachOn.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
        btnCoachOff.setFont(Font.font(uiFont, FontWeight.BOLD, 12));
        btnCoachOn.setMinWidth(74);
        btnCoachOff.setMinWidth(74);
        btnCoachOn.setCursor(Cursor.HAND);
        btnCoachOff.setCursor(Cursor.HAND);

        Runnable refreshCoachButtons = () -> {
            boolean on = selectedCoach.get();
            btnCoachOn.setStyle(segmentStyle(on, INK));
            btnCoachOn.setTextFill(Color.valueOf(on ? "#FFFFFF" : INK));
            btnCoachOff.setStyle(segmentStyle(!on, INK));
            btnCoachOff.setTextFill(Color.valueOf(!on ? "#FFFFFF" : INK));
        };

        btnCoachOn.setOnAction(e -> {
            selectedCoach.set(true);
            refreshCoachButtons.run();
        });
        btnCoachOff.setOnAction(e -> {
            selectedCoach.set(false);
            refreshCoachButtons.run();
        });

        HBox coachRow = new HBox(12, lblCoach, new HBox(6, btnCoachOn, btnCoachOff));
        coachRow.setAlignment(Pos.CENTER_LEFT);

        VBox optionsBox = new VBox(10, lblOptHeader, firstRow, coachRow);
        optionsBox.setPadding(new Insets(10, 14, 12, 14));
        optionsBox.setStyle("-fx-background-color: #FFFFFF; -fx-background-radius: 6; -fx-border-color: " + RULE + "; -fx-border-radius: 6;");

        // Footer Buttons
        Button btnCancel = new Button("Cancel");
        btnCancel.setFont(Font.font(uiFont, FontWeight.BOLD, 13));
        btnCancel.setTextFill(Color.valueOf(INK));
        btnCancel.setStyle("-fx-background-color: " + PANEL + "; -fx-background-radius: 4; " +
                "-fx-border-color: #8E968C; -fx-border-radius: 4; -fx-padding: 8 16;");
        btnCancel.setCursor(Cursor.HAND);
        btnCancel.setOnAction(e -> dialog.close());

        btnStart.setOnAction(e -> {
            result.set(new MatchConfig(selectedProfile.get(), selectedFirstMover.get(), selectedCoach.get()));
            dialog.close();
        });

        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);
        HBox footer = new HBox(10, footerSpacer, btnCancel, btnStart);
        footer.setAlignment(Pos.CENTER_RIGHT);

        refreshCardStyles.run();
        refreshFirstButtons.run();
        refreshCoachButtons.run();

        root.getChildren().addAll(headerBox, lblOppHeader, cardsBox, divider, optionsBox, footer);

        Scene scene = new Scene(root, 490, 505);
        dialog.setScene(scene);
        dialog.showAndWait();

        return Optional.ofNullable(result.get());
    }

    private static String segmentStyle(boolean active, String activeHex) {
        if (active) {
            return "-fx-background-color: " + activeHex + "; -fx-background-radius: 4; " +
                    "-fx-border-color: " + activeHex + "; -fx-border-radius: 4; -fx-padding: 6 12;";
        }
        return "-fx-background-color: " + PANEL + "; -fx-background-radius: 4; " +
                "-fx-border-color: " + RULE + "; -fx-border-radius: 4; -fx-padding: 6 12;";
    }
}
