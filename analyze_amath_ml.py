import numpy as np
import pandas as pd
import lightgbm as lgb
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import accuracy_score, log_loss, roc_auc_score
from sklearn.model_selection import GroupShuffleSplit
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

DATA_PATH = "data/selfplay_dataset.csv"
FEATURE_COLS = [
    "is_first_player", "turn_num", "tiles_in_bag", "score_diff",
    "action_type", "raw_score", "tiles_used", "is_bingo",
    "used_blanks", "leave_count", "rack_blanks", "rack_equals",
    "leave_add_sub", "rack_mul_div", "leave_nums", "rack_heavy_tiles",
    "leave_zeros", "rack_duplicate_count", "leave_score_sum", "occupied_cells",
    "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e",
    "rack_leave_equity", "rack_awkward_heavy", "rack_num_op_imbalance",
    "rack_bingo_potential", "open_3e_lanes", "open_2e_lanes",
    "score_diff_scaled", "unseen_blanks_ratio", "unseen_equals_ratio",
    "net_key_tile_advantage", "opp_lane_threat", "expected_post_draw_equity",
]
BASELINE_COLS = ["score_diff", "tiles_in_bag"]

df = pd.read_csv(DATA_PATH)
win_booster = lgb.Booster(model_file="models/win_prob_lgbm.txt")
spread_booster = lgb.Booster(model_file="models/future_spread_lgbm.txt")

win_df = df[df["final_win"] != 0.5].reset_index(drop=True)
gss = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
tr_idx, va_idx = next(gss.split(win_df, groups=win_df["game_id"]))
va_df = win_df.loc[va_idx].reset_index(drop=True)

lr = make_pipeline(StandardScaler(), LogisticRegression(max_iter=1000, random_state=42))
lr.fit(win_df.loc[tr_idx, BASELINE_COLS], win_df.loc[tr_idx, "final_win"].astype(int))
va_df["base_prob"] = lr.predict_proba(va_df[BASELINE_COLS])[:, 1]
va_df["pred_prob"] = win_booster.predict(va_df[FEATURE_COLS])

# =========================================================================
# 1. Win Probability Comparison Across 4 Standard Game Phases
# =========================================================================
print("=== 1. Win Probability Model vs. 2-Feature Baseline (Held-Out 20% Games) ===")
phases = [
    ("Overall", np.ones(len(va_df), dtype=bool)),
    ("Early Game (bag >= 50)", va_df["tiles_in_bag"] >= 50),
    ("Mid Game (15 <= bag < 50)", (va_df["tiles_in_bag"] >= 15) & (va_df["tiles_in_bag"] < 50)),
    ("Late Game (bag < 15)", va_df["tiles_in_bag"] < 15),
]

for name, mask in phases:
    sub = va_df[mask]
    y_true = sub["final_win"].astype(int)
    b_auc = roc_auc_score(y_true, sub["base_prob"])
    l_auc = roc_auc_score(y_true, sub["pred_prob"])
    b_ll = log_loss(y_true, sub["base_prob"])
    l_ll = log_loss(y_true, sub["pred_prob"])
    acc = accuracy_score(y_true, (sub["pred_prob"] >= 0.5).astype(int))
    print(
        f"  {name:<26} | n={len(sub):5d} | Base AUC={b_auc:.4f} | LGB AUC={l_auc:.4f} ({l_auc - b_auc:+.4f}) "
        f"| LL={l_ll:.4f} ({l_ll - b_ll:+.4f}) | Acc={acc*100:.1f}%"
    )

# =========================================================================
# 2. Learned Tile, Rack & Board Prices via TreeSHAP (Future Spread pts)
# =========================================================================
mid_play = va_df[(va_df["action_type"] == 2) & (va_df["tiles_in_bag"] >= 15)].reset_index(drop=True)
X_mid = mid_play[FEATURE_COLS]
shap_matrix = spread_booster.predict(X_mid, pred_contrib=True)

print(f"\n=== 2. AI Learned Tile & Board Prices (Early/Mid PLAY, n={len(mid_play):,}) ===")
inspect_discrete = [
    ("rack_blanks", [0, 1, 2], "Kept BLANK tiles in leave"),
    ("rack_equals", [0, 1, 2, 3], "Kept '=' tiles in leave"),
    ("leave_add_sub", [0, 1, 2, 3], "Kept + / - / +/- operators"),
    ("rack_mul_div", [0, 1, 2, 3], "Kept x / div / x-div operators"),
    ("rack_heavy_tiles", [0, 1, 2, 3], "Kept 2-digit tiles in leave"),
    ("rack_duplicate_count", [0, 1, 2, 3], "Duplicate non-blank tiles"),
    ("used_blanks", [0, 1, 2], "Spent BLANK tiles this turn"),
    ("exposed_3e", [0, 1], "Directly exposed 3E square"),
    ("exposed_2e", [0, 1, 2], "Directly exposed 2E square"),
    ("open_3e_lanes", [0, 1, 2, 4], "Reachable open 3E strike lanes"),
]

for col, vals, desc in inspect_discrete:
    f_idx = FEATURE_COLS.index(col)
    f_shap = shap_matrix[:, f_idx]
    base_mask = (mid_play[col] == 0)
    base_val = f_shap[base_mask].mean() if base_mask.any() else 0.0
    print(f"[{col}] {desc}")
    for v in vals:
        m = (mid_play[col] == v)
        cnt = int(m.sum())
        if cnt < 5:
            print(f"    = {v} : (n={cnt:5d})  insufficient samples")
        else:
            delta = f_shap[m].mean() - base_val
            print(f"    = {v} : {delta:+6.2f} pts   (n={cnt:5d})")
    print()

print("=== 3. Continuous Sprint 3 Feature Correlations with TreeSHAP (Early/Mid) ===")
for col in [
    "rack_leave_equity",
    "rack_bingo_potential",
    "rack_num_op_imbalance",
    "unseen_blanks_ratio",
    "net_key_tile_advantage",
    "opp_lane_threat",
    "expected_post_draw_equity",
]:
    f_idx = FEATURE_COLS.index(col)
    corr = np.corrcoef(mid_play[col].to_numpy(), shap_matrix[:, f_idx])[0, 1]
    mean_abs = np.mean(np.abs(shap_matrix[:, f_idx]))
    print(f"  {col:<26} | mean|SHAP|={mean_abs:5.2f} pts | corr(val, SHAP)={corr:+.3f}")
