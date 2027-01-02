import json
from pathlib import Path
import numpy as np
import pandas as pd
import lightgbm as lgb
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    log_loss,
    mean_absolute_error,
    roc_auc_score,
    root_mean_squared_error,
)
from sklearn.model_selection import GroupKFold, GroupShuffleSplit
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

DATA_PATH = Path("data/selfplay_dataset.csv")
MODEL_DIR = Path("models")
MODEL_DIR.mkdir(exist_ok=True)
PARITY_OUT_PATH = Path("src/test/resources/win_prob_parity_vectors.csv")
PARITY_OUT_PATH.parent.mkdir(parents=True, exist_ok=True)

# Exact 36-feature schema matching FeatureExtractor.FEATURE_NAMES 1-to-1
FEATURE_COLS = [
    # 0..23 (backward-compatible slots)
    "is_first_player", "turn_num", "tiles_in_bag", "score_diff",
    "action_type", "raw_score", "tiles_used", "is_bingo",
    "used_blanks", "leave_count", "rack_blanks", "rack_equals",
    "leave_add_sub", "rack_mul_div", "leave_nums", "rack_heavy_tiles",
    "leave_zeros", "rack_duplicate_count", "leave_score_sum", "occupied_cells",
    "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e",
    # 24..35 (Sprint 3 Early/Mid-game domain features)
    "rack_leave_equity", "rack_awkward_heavy", "rack_num_op_imbalance",
    "rack_bingo_potential", "open_3e_lanes", "open_2e_lanes",
    "score_diff_scaled", "unseen_blanks_ratio", "unseen_equals_ratio",
    "net_key_tile_advantage", "opp_lane_threat", "expected_post_draw_equity",
]
BASELINE_COLS = ["score_diff", "tiles_in_bag"]

assert len(FEATURE_COLS) == 36, f"Expected 36 features, got {len(FEATURE_COLS)}"


def compute_phase_weights(tiles_in_bag: np.ndarray, early_w: float, mid_w: float) -> np.ndarray:
    w = np.ones(len(tiles_in_bag), dtype=np.float64)
    w[tiles_in_bag >= 50] = early_w
    w[(tiles_in_bag >= 15) & (tiles_in_bag < 50)] = mid_w
    return w


def phase_masks(tiles_in_bag: np.ndarray):
    return [
        ("Overall", np.ones(len(tiles_in_bag), dtype=bool)),
        ("Early Game (bag >= 50)", tiles_in_bag >= 50),
        ("Mid Game (15 <= bag < 50)", (tiles_in_bag >= 15) & (tiles_in_bag < 50)),
        ("Late Game (bag < 15)", tiles_in_bag < 15),
    ]


def evaluate_buckets(y_true: np.ndarray, p_base: np.ndarray, p_lgb: np.ndarray, bag: np.ndarray):
    rows = []
    for label, mask in phase_masks(bag):
        yt = y_true[mask]
        pb = np.clip(p_base[mask], 1e-12, 1.0 - 1e-12)
        pl = np.clip(p_lgb[mask], 1e-12, 1.0 - 1e-12)
        b_auc = roc_auc_score(yt, pb)
        l_auc = roc_auc_score(yt, pl)
        b_ll = log_loss(yt, pb)
        l_ll = log_loss(yt, pl)
        l_acc = accuracy_score(yt, (pl >= 0.5).astype(int))
        rows.append({
            "phase": label,
            "n": int(mask.sum()),
            "base_auc": b_auc,
            "lgb_auc": l_auc,
            "delta_auc": l_auc - b_auc,
            "base_ll": b_ll,
            "lgb_ll": l_ll,
            "delta_ll": l_ll - b_ll,
            "lgb_acc": l_acc,
        })
    return rows


def print_comparison_table(title: str, rows):
    print(f"\n=== {title} ===")
    header = (
        f"{'Phase':<26} | {'N':>7} | {'Base AUC':>8} | {'LGBM AUC':>8} | {'dAUC':>8} | "
        f"{'Base LL':>8} | {'LGBM LL':>8} | {'dLL':>8} | {'Acc':>6}"
    )
    print(header)
    print("-" * len(header))
    for r in rows:
        print(
            f"{r['phase']:<26} | {r['n']:>7d} | {r['base_auc']:>8.4f} | {r['lgb_auc']:>8.4f} | "
            f"{r['delta_auc']:>+8.4f} | {r['base_ll']:>8.4f} | {r['lgb_ll']:>8.4f} | "
            f"{r['delta_ll']:>+8.4f} | {r['lgb_acc']*100:>5.1f}%"
        )


def train_lgb_binary(X_tr, y_tr, X_va, y_va, params: dict, tr_weights=None, num_boost_round=1800, early_stop=70):
    dtrain = lgb.Dataset(X_tr, label=y_tr, weight=tr_weights, feature_name=FEATURE_COLS, free_raw_data=False)
    dval = lgb.Dataset(X_va, label=y_va, feature_name=FEATURE_COLS, reference=dtrain, free_raw_data=False)
    booster = lgb.train(
        params,
        dtrain,
        num_boost_round=num_boost_round,
        valid_sets=[dval],
        callbacks=[lgb.early_stopping(early_stop, verbose=False)],
    )
    return booster


def main():
    df = pd.read_csv(DATA_PATH)
    missing = [c for c in FEATURE_COLS if c not in df.columns]
    assert not missing, f"Missing expected feature columns in {DATA_PATH}: {missing}"

    print(f"Loaded {len(df):,} rows from {df['game_id'].nunique():,} games ({len(FEATURE_COLS)} features)")
    print("Action distribution (0=PASS, 1=EXCHANGE, 2=PLAY):")
    print(df["action_type"].value_counts().sort_index().to_dict())

    win_df = df[df["final_win"] != 0.5].reset_index(drop=True)
    X_all = win_df[FEATURE_COLS]
    X_base = win_df[BASELINE_COLS]
    y_all = win_df["final_win"].astype(int).to_numpy()
    groups = win_df["game_id"].to_numpy()
    bag_all = win_df["tiles_in_bag"].to_numpy()

    # =========================================================================
    # 1. STRICT 5-FOLD GroupKFold (ZERO GAME LEAKAGE): BASELINE + TUNING
    # =========================================================================
    gkf = GroupKFold(n_splits=5)
    folds = list(gkf.split(X_all, y_all, groups=groups))
    for fi, (tr_idx, va_idx) in enumerate(folds):
        tr_games = set(groups[tr_idx])
        va_games = set(groups[va_idx])
        assert tr_games.isdisjoint(va_games), f"Data leakage detected in fold {fi}!"

    # Baseline Logistic Regression (ONLY score_diff & tiles_in_bag)
    oof_base = np.zeros(len(win_df), dtype=np.float64)
    for tr_idx, va_idx in folds:
        lr = make_pipeline(
            StandardScaler(),
            LogisticRegression(max_iter=1000, random_state=42),
        )
        lr.fit(X_base.iloc[tr_idx], y_all[tr_idx])
        oof_base[va_idx] = lr.predict_proba(X_base.iloc[va_idx])[:, 1]

    # Candidate LightGBM configurations tuned for Early/Mid feature utilization + fast pure-Java inference
    candidate_configs = [
        (
            "LGB_31_unweighted",
            {
                "objective": "binary",
                "metric": "binary_logloss",
                "learning_rate": 0.025,
                "num_leaves": 31,
                "min_child_samples": 80,
                "feature_fraction": 0.68,
                "bagging_fraction": 0.80,
                "bagging_freq": 1,
                "lambda_l1": 1.0,
                "lambda_l2": 3.0,
                "seed": 42,
                "verbose": -1,
                "n_jobs": -1,
            },
            (1.0, 1.0),
        ),
        (
            "LGB_31_phase_weighted",
            {
                "objective": "binary",
                "metric": "binary_logloss",
                "learning_rate": 0.025,
                "num_leaves": 31,
                "min_child_samples": 80,
                "feature_fraction": 0.65,
                "bagging_fraction": 0.80,
                "bagging_freq": 1,
                "lambda_l1": 1.0,
                "lambda_l2": 3.0,
                "seed": 42,
                "verbose": -1,
                "n_jobs": -1,
            },
            (1.30, 1.15),
        ),
        (
            "LGB_23_phase_weighted",
            {
                "objective": "binary",
                "metric": "binary_logloss",
                "learning_rate": 0.025,
                "num_leaves": 23,
                "min_child_samples": 100,
                "feature_fraction": 0.65,
                "bagging_fraction": 0.80,
                "bagging_freq": 1,
                "lambda_l1": 1.5,
                "lambda_l2": 4.0,
                "seed": 42,
                "verbose": -1,
                "n_jobs": -1,
            },
            (1.30, 1.15),
        ),
        (
            "LGB_47_regularized",
            {
                "objective": "binary",
                "metric": "binary_logloss",
                "learning_rate": 0.025,
                "num_leaves": 47,
                "min_child_samples": 100,
                "feature_fraction": 0.62,
                "bagging_fraction": 0.80,
                "bagging_freq": 1,
                "lambda_l1": 2.0,
                "lambda_l2": 5.0,
                "seed": 42,
                "verbose": -1,
                "n_jobs": -1,
            },
            (1.25, 1.12),
        ),
    ]

    print("\n=== 5-Fold GroupKFold Hyperparameter Sweep (Unweighted OOF Evaluation) ===")
    best_choice = None
    for name, params, (early_w, mid_w) in candidate_configs:
        oof_pred = np.zeros(len(win_df), dtype=np.float64)
        fold_trees = []
        for tr_idx, va_idx in folds:
            tr_w = compute_phase_weights(bag_all[tr_idx], early_w, mid_w) if (early_w != 1.0 or mid_w != 1.0) else None
            booster = train_lgb_binary(
                X_all.iloc[tr_idx], y_all[tr_idx],
                X_all.iloc[va_idx], y_all[va_idx],
                params=params,
                tr_weights=tr_w,
            )
            oof_pred[va_idx] = booster.predict(X_all.iloc[va_idx], num_iteration=booster.best_iteration)
            fold_trees.append(booster.best_iteration)

        bucket_rows = evaluate_buckets(y_all, oof_base, oof_pred, bag_all)
        avg_trees = float(np.mean(fold_trees))
        overall_ll = bucket_rows[0]["lgb_ll"]
        early_auc = bucket_rows[1]["lgb_auc"]
        mid_auc = bucket_rows[2]["lgb_auc"]
        overall_auc = bucket_rows[0]["lgb_auc"]
        print(
            f"  {name:<24} | Trees={avg_trees:5.1f} | All AUC={overall_auc:.4f} LL={overall_ll:.4f} | "
            f"Early AUC={early_auc:.4f} | Mid AUC={mid_auc:.4f} | Late AUC={bucket_rows[3]['lgb_auc']:.4f}"
        )

        # Rank by unweighted OOF LogLoss + Early/Mid AUC while keeping tree count compact (<= 700)
        tree_penalty = 0.01 if avg_trees > 700 else 0.0
        objective_score = (early_auc + mid_auc + overall_auc) - 0.5 * overall_ll - tree_penalty
        if best_choice is None or objective_score > best_choice["score"]:
            best_choice = {
                "name": name,
                "params": params,
                "weights": (early_w, mid_w),
                "oof_pred": oof_pred,
                "bucket_rows": bucket_rows,
                "avg_trees": avg_trees,
                "score": objective_score,
            }

    print(f"\nSelected Best Config: {best_choice['name']} (avg trees={best_choice['avg_trees']:.1f})")
    print_comparison_table(
        f"5-Fold GroupKFold OOF Benchmark ({best_choice['name']} vs 2-Feature Logistic Regression)",
        best_choice["bucket_rows"],
    )

    # =========================================================================
    # 2. FINAL PRODUCTION EXPORT (80/20 GroupShuffleSplit by game_id, seed=42)
    # =========================================================================
    gss = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
    tr_idx, va_idx = next(gss.split(X_all, y_all, groups=groups))
    assert set(groups[tr_idx]).isdisjoint(set(groups[va_idx])), "Data leakage in GroupShuffleSplit!"

    early_w, mid_w = best_choice["weights"]
    tr_w = compute_phase_weights(bag_all[tr_idx], early_w, mid_w) if (early_w != 1.0 or mid_w != 1.0) else None
    win_booster = train_lgb_binary(
        X_all.iloc[tr_idx], y_all[tr_idx],
        X_all.iloc[va_idx], y_all[va_idx],
        params=best_choice["params"],
        tr_weights=tr_w,
    )

    lr_holdout = make_pipeline(StandardScaler(), LogisticRegression(max_iter=1000, random_state=42))
    lr_holdout.fit(X_base.iloc[tr_idx], y_all[tr_idx])
    va_base = lr_holdout.predict_proba(X_base.iloc[va_idx])[:, 1]
    va_lgb = win_booster.predict(X_all.iloc[va_idx], num_iteration=win_booster.best_iteration)

    holdout_rows = evaluate_buckets(y_all[va_idx], va_base, va_lgb, bag_all[va_idx])
    print_comparison_table(
        f"Held-Out 20% Games Validation (Exported Model: {win_booster.best_iteration} trees)",
        holdout_rows,
    )

    win_model_path = MODEL_DIR / "win_prob_lgbm.txt"
    win_booster.save_model(str(win_model_path), num_iteration=win_booster.best_iteration)
    print(f"\nExported Win-Prob LightGBM model -> {win_model_path} ({win_booster.best_iteration} trees)")

    # =========================================================================
    # 3. EXPORT 36 STRATIFIED PARITY VECTORS FOR JUnit 5 Python<->Java PARITY TEST
    # =========================================================================
    va_df = win_df.iloc[va_idx].reset_index(drop=True)
    va_probs = va_lgb
    parity_parts = []
    rng = np.random.default_rng(42)
    for _, mask in phase_masks(va_df["tiles_in_bag"].to_numpy())[1:]:
        idxs = np.where(mask)[0]
        pick = rng.choice(idxs, size=min(12, len(idxs)), replace=False)
        sub = va_df.iloc[pick][FEATURE_COLS].copy()
        sub["expected_prob"] = va_probs[pick]
        parity_parts.append(sub)

    parity_df = pd.concat(parity_parts, ignore_index=True)
    parity_df.to_csv(PARITY_OUT_PATH, index=False, float_format="%.15g")
    print(f"Exported {len(parity_df)} stratified parity test vectors -> {PARITY_OUT_PATH}")

    # =========================================================================
    # 4. AUXILIARY FUTURE SPREAD REGRESSOR (36 FEATURES)
    # =========================================================================
    gss_reg = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
    r_tr_idx, r_va_idx = next(gss_reg.split(df, groups=df["game_id"]))
    dtr_reg = lgb.Dataset(df.loc[r_tr_idx, FEATURE_COLS], label=df.loc[r_tr_idx, "future_spread"], feature_name=FEATURE_COLS)
    dva_reg = lgb.Dataset(df.loc[r_va_idx, FEATURE_COLS], label=df.loc[r_va_idx, "future_spread"], feature_name=FEATURE_COLS, reference=dtr_reg)
    reg_params = {
        "objective": "regression",
        "metric": "l2",
        "learning_rate": 0.03,
        "num_leaves": 31,
        "min_child_samples": 60,
        "feature_fraction": 0.75,
        "bagging_fraction": 0.80,
        "bagging_freq": 1,
        "lambda_l1": 1.0,
        "lambda_l2": 3.0,
        "seed": 42,
        "verbose": -1,
        "n_jobs": -1,
    }
    spread_booster = lgb.train(
        reg_params,
        dtr_reg,
        num_boost_round=1500,
        valid_sets=[dva_reg],
        callbacks=[lgb.early_stopping(50, verbose=False)],
    )
    va_spread_pred = spread_booster.predict(df.loc[r_va_idx, FEATURE_COLS], num_iteration=spread_booster.best_iteration)
    print("\n=== Auxiliary Model: Future Spread Regressor (Validation) ===")
    print(f"Trees: {spread_booster.best_iteration}")
    print(f"MAE  : {mean_absolute_error(df.loc[r_va_idx, 'future_spread'], va_spread_pred):.2f} pts")
    print(f"RMSE : {root_mean_squared_error(df.loc[r_va_idx, 'future_spread'], va_spread_pred):.2f} pts")
    spread_booster.save_model(str(MODEL_DIR / "future_spread_lgbm.txt"), num_iteration=spread_booster.best_iteration)

    # =========================================================================
    # 5. FEATURE IMPORTANCE REPORT (WIN-PROB GAIN % + SPREAD GAIN)
    # =========================================================================
    win_gain = win_booster.feature_importance(importance_type="gain", iteration=win_booster.best_iteration)
    win_split = win_booster.feature_importance(importance_type="split", iteration=win_booster.best_iteration)
    spread_gain = spread_booster.feature_importance(importance_type="gain", iteration=spread_booster.best_iteration)
    total_win_gain = max(1e-9, float(np.sum(win_gain)))

    imp = pd.DataFrame({
        "feature": FEATURE_COLS,
        "win_gain_pct": (win_gain / total_win_gain) * 100.0,
        "win_gain": win_gain,
        "win_splits": win_split,
        "spread_gain": spread_gain,
    }).sort_values("win_gain", ascending=False)

    print("\n=== Top 15 Features (Win-Probability LightGBM Gain) ===")
    print(imp.head(15)[["feature", "win_gain_pct", "win_splits", "spread_gain"]].to_string(
        index=False,
        formatters={"win_gain_pct": "{:.2f}%".format, "spread_gain": "{:,.0f}".format},
    ))

    # Early/Mid-game SHAP mean(|contrib|) to show what actually drives Early & Mid decisions
    early_mid_mask = va_df["tiles_in_bag"].to_numpy() >= 15
    em_sample = va_df.loc[early_mid_mask, FEATURE_COLS].sample(n=min(4000, int(early_mid_mask.sum())), random_state=42)
    shap_vals = win_booster.predict(em_sample, num_iteration=win_booster.best_iteration, pred_contrib=True)[:, :-1]
    mean_abs_shap = np.mean(np.abs(shap_vals), axis=0)
    shap_df = pd.DataFrame({
        "feature": FEATURE_COLS,
        "mean_abs_logodds": mean_abs_shap,
    }).sort_values("mean_abs_logodds", ascending=False)

    print("\n=== Top 12 Early/Mid-Game Drivers (Mean |TreeSHAP| in Log-Odds, bag >= 15) ===")
    print(shap_df.head(12).to_string(index=False, formatters={"mean_abs_logodds": "{:.4f}".format}))


if __name__ == "__main__":
    main()
