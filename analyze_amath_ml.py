import pandas as pd
import numpy as np
import lightgbm as lgb
from sklearn.model_selection import GroupShuffleSplit
from sklearn.metrics import roc_auc_score, accuracy_score

DATA_PATH = "data/selfplay_dataset.csv"
FEATURE_COLS = [
    "is_first_player", "turn_num", "tiles_in_bag", "score_diff",
    "action_type", "raw_score", "tiles_used", "is_bingo", "used_blanks",
    "leave_count", "leave_blanks", "leave_eq", "leave_add_sub", "leave_mul_div",
    "leave_nums", "leave_heavy", "leave_zeros", "leave_dups", "leave_score_sum",
    "occupied_cells", "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e"
]

df = pd.read_csv(DATA_PATH)
win_booster = lgb.Booster(model_file="models/win_prob_lgbm.txt")
spread_booster = lgb.Booster(model_file="models/future_spread_lgbm.txt")

# ใช้ Validation Split เดียวกับตอนเทรน (ดูผลบนเกมที่โมเดลไม่เคยเห็น)
gss = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
_, va_idx = next(gss.split(df, groups=df["game_id"]))
va_df = df.loc[va_idx].reset_index(drop=True)

# =========================================================================
# 1. เช็กความแม่น Win Probability แยกตามช่วงเกม
# =========================================================================
print("=== 1. Win Probability Accuracy by Game Phase ===")
win_va = va_df[va_df["final_win"] != 0.5].copy()
win_va["pred_prob"] = win_booster.predict(win_va[FEATURE_COLS])

phases = [
    ("Opening (bag 65-84)", win_va["tiles_in_bag"] >= 65),
    ("Mid-Game (bag 20-64)", (win_va["tiles_in_bag"] >= 20) & (win_va["tiles_in_bag"] < 65)),
    ("Late-Game (bag 1-19)", (win_va["tiles_in_bag"] >= 1) & (win_va["tiles_in_bag"] < 20)),
    ("Endgame (bag 0)",      win_va["tiles_in_bag"] == 0),
]

for name, mask in phases:
    sub = win_va[mask]
    y_true = sub["final_win"].astype(int)
    auc = roc_auc_score(y_true, sub["pred_prob"])
    acc = accuracy_score(y_true, (sub["pred_prob"] >= 0.5).astype(int))
    print(f"  {name:<22} | n={len(sub):5d} | AUC={auc:.4f} | Acc={acc*100:.1f}%")

# =========================================================================
# 2. แงะ "ราคาประเมินเบี้ย & เกมรับ" ด้วย TreeSHAP (หน่วย: แต้ม Future Spread)
# =========================================================================
mid_play = va_df[(va_df["action_type"] == 2) & (va_df["tiles_in_bag"] >= 10)].reset_index(drop=True)
X_mid = mid_play[FEATURE_COLS]
shap_matrix = spread_booster.predict(X_mid, pred_contrib=True)  # shape: (N, 25)

print(f"\n=== 2. AI Learned Tile & Defense Prices (Mid-Game PLAY, n={len(mid_play):,}) ===")
print("   (ค่าบวก = เก็บไว้แล้วได้เปรียบในอนาคต | ค่าลบ = เสียเปรียบ, เทียบกับฐานเมื่อค่า=0)\n")

inspect_features = [
    ("leave_blanks",  [0, 1, 2],       "เก็บ BLANK ไว้ในมือ"),
    ("leave_eq",      [0, 1, 2, 3],    "เก็บ '=' ไว้ในมือ"),
    ("leave_add_sub", [0, 1, 2, 3],    "เก็บเครื่องหมาย + / - / +/-"),
    ("leave_mul_div", [0, 1, 2, 3],    "เก็บเครื่องหมาย x / ÷ / x÷"),
    ("leave_heavy",   [0, 1, 2, 3],    "เก็บเลข 2 หลักค้างมือ"),
    ("leave_zeros",   [0, 1, 2],       "เก็บเลข 0 ค้างมือ"),
    ("leave_dups",    [0, 1, 2, 3],    "จำนวนเบี้ยซ้ำในมือ"),
    ("used_blanks",   [0, 1, 2],       "เผา BLANK ลงตานี้ (ผลกระทบต่ออนาคต)"),
    ("exposed_2e",    [0, 1, 2],       "เปิดช่อง 2E ติดเบี้ยที่วาง"),
    ("exposed_3e",    [0, 1],          "เปิดช่อง 3E ติดเบี้ยที่วาง"),
]

for col, vals, desc in inspect_features:
    f_idx = FEATURE_COLS.index(col)
    f_shap = shap_matrix[:, f_idx]

    base_mask = (mid_play[col] == 0)
    base_val = f_shap[base_mask].mean() if base_mask.any() else 0.0

    print(f"[{col}] {desc}")
    for v in vals:
        m = (mid_play[col] == v)
        cnt = int(m.sum())
        if cnt < 5:
            print(f"    = {v} : (n={cnt:5d})  ข้อมูลน้อยเกินไป")
        else:
            delta = f_shap[m].mean() - base_val
            print(f"    = {v} : {delta:+6.2f} pts   (n={cnt:5d})")
    print()