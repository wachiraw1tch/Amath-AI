import pandas as pd
import numpy as np
import lightgbm as lgb
from sklearn.model_selection import GroupShuffleSplit
from sklearn.metrics import roc_auc_score, log_loss, accuracy_score, mean_absolute_error, root_mean_squared_error
from pathlib import Path

DATA_PATH = "data/selfplay_dataset.csv"
MODEL_DIR = Path("models")
MODEL_DIR.mkdir(exist_ok=True)

FEATURE_COLS = [
    "is_first_player", "turn_num", "tiles_in_bag", "score_diff",
    "action_type", "raw_score", "tiles_used", "is_bingo", "used_blanks",
    "leave_count", "leave_blanks", "leave_eq", "leave_add_sub", "leave_mul_div",
    "leave_nums", "leave_heavy", "leave_zeros", "leave_dups", "leave_score_sum",
    "occupied_cells", "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e"
]

df = pd.read_csv(DATA_PATH)
print(f"Loaded {len(df):,} rows from {df['game_id'].nunique():,} games")
print("Action distribution (0=PASS, 1=SWAP, 2=PLAY):")
print(df["action_type"].value_counts().sort_index().to_dict())

# =========================================================================
# MODEL 1: WIN PROBABILITY CLASSIFIER (สำหรับ Eval Bar / กราฟโอกาสชนะ)
# =========================================================================
win_df = df[df["final_win"] != 0.5].reset_index(drop=True)
gss = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
tr_idx, va_idx = next(gss.split(win_df, groups=win_df["game_id"]))

X_tr, y_tr = win_df.loc[tr_idx, FEATURE_COLS], win_df.loc[tr_idx, "final_win"].astype(int)
X_va, y_va = win_df.loc[va_idx, FEATURE_COLS], win_df.loc[va_idx, "final_win"].astype(int)

win_model = lgb.LGBMClassifier(
    n_estimators=1500,
    learning_rate=0.03,
    num_leaves=31,
    subsample_for_bin=50000,
    colsample_bytree=0.8,
    subsample=0.8,
    min_child_samples=40,
    random_state=42,
    verbose=-1
)

win_model.fit(
    X_tr, y_tr,
    eval_set=[(X_va, y_va)],
    callbacks=[lgb.early_stopping(50, verbose=False)]
)

va_prob = win_model.predict_proba(X_va)[:, 1]
print("\n=== MODEL 1: Win Probability (Validation) ===")
print(f"ROC-AUC  : {roc_auc_score(y_va, va_prob):.4f}")
print(f"Log Loss : {log_loss(y_va, va_prob):.4f}")
print(f"Accuracy : {accuracy_score(y_va, (va_prob >= 0.5).astype(int)):.4f}")

win_model.booster_.save_model(str(MODEL_DIR / "win_prob_lgbm.txt"))

# =========================================================================
# MODEL 2: FUTURE SPREAD REGRESSOR (แทนสูตร Leave - DefPenalty ของบอท)
# สูตรเลือกท่าของ MLBot จะเป็น: Equity = raw_score + predicted_future_spread
# =========================================================================
gss_reg = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
r_tr_idx, r_va_idx = next(gss_reg.split(df, groups=df["game_id"]))

Xr_tr, yr_tr = df.loc[r_tr_idx, FEATURE_COLS], df.loc[r_tr_idx, "future_spread"]
Xr_va, yr_va = df.loc[r_va_idx, FEATURE_COLS], df.loc[r_va_idx, "future_spread"]

spread_model = lgb.LGBMRegressor(
    n_estimators=1500,
    learning_rate=0.03,
    num_leaves=31,
    colsample_bytree=0.8,
    subsample=0.8,
    min_child_samples=40,
    random_state=42,
    verbose=-1
)

spread_model.fit(
    Xr_tr, yr_tr,
    eval_set=[(Xr_va, yr_va)],
    callbacks=[lgb.early_stopping(50, verbose=False)]
)

va_pred = spread_model.predict(Xr_va)
print("\n=== MODEL 2: Future Spread Regressor (Validation) ===")
print(f"MAE  : {mean_absolute_error(yr_va, va_pred):.2f} pts")
print(f"RMSE : {root_mean_squared_error(yr_va, va_pred):.2f} pts")

spread_model.booster_.save_model(str(MODEL_DIR / "future_spread_lgbm.txt"))

# =========================================================================
# FEATURE IMPORTANCE (เช็กว่าโมเดลอ่านเกม A-Math ออกจริงไหม)
# =========================================================================
imp = pd.DataFrame({
    "feature": FEATURE_COLS,
    "win_gain": win_model.booster_.feature_importance(importance_type="gain"),
    "spread_gain": spread_model.booster_.feature_importance(importance_type="gain"),
}).sort_values("spread_gain", ascending=False)

print("\n=== Top 12 Features (by Future Spread Gain) ===")
print(imp.head(12).to_string(index=False))