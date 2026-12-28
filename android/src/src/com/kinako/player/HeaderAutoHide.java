package com.kinako.player;

/**
 * スクロールで上部エリア（タイトル〜検索〜タブ）を隠す／出す判定。
 *
 * v0.3.12 の不安定さへの対策として、判定は安定優先に振ってある:
 * - 隠すより、出す方にずっと大きな移動量を要求する（ヒステリシス）。
 *   一度隠れたら、上方向にしっかりスクロールするか最上部に戻るまで
 *   再表示しない。小刻みな方向変化では開閉を繰り返さない。
 * - 方向が変わったら蓄積を捨てるので、行ったり来たりの微小な動きは
 *   どちらの閾値にも届かない。
 * - 開閉直後は短いクールダウンを置き、その間の移動量は数えない。
 *   レイアウト変化由来の見かけの移動で即座に反転するのを防ぐ。
 *
 * 移動量 deltaPx は「下方向にスクロールした量」を正とする。
 * このクラスは Android に依存しない純粋ロジックで、JVM テストできる。
 */
public final class HeaderAutoHide {

    public enum Action { NONE, HIDE, SHOW }

    private final float hideThresholdPx;
    private final float showThresholdPx;
    private final long cooldownMs;

    private boolean hidden = false;
    private float accumPx = 0f;
    private long lastToggleMs = Long.MIN_VALUE / 2;

    /**
     * @param hideThresholdPx 下方向にこれだけスクロールしたら隠す
     * @param showThresholdPx 上方向にこれだけスクロールしたら出す
     *                        （hide より大きくしてヒステリシスを作る）
     * @param cooldownMs      開閉直後に判定を止める時間
     */
    public HeaderAutoHide(float hideThresholdPx, float showThresholdPx,
                          long cooldownMs) {
        this.hideThresholdPx = hideThresholdPx;
        this.showThresholdPx = showThresholdPx;
        this.cooldownMs = cooldownMs;
    }

    public boolean isHidden() {
        return hidden;
    }

    /** 外部要因（タブ切替・検索入力など）で表示に戻す。 */
    public void forceShow(long nowMs) {
        hidden = false;
        accumPx = 0f;
        lastToggleMs = nowMs;
    }

    /**
     * スクロール移動を受けて開閉を判定する。
     *
     * @param deltaPx      下方向スクロール量（上方向は負）
     * @param atTop        一覧が最上部にある
     * @param canHide      隠してよい位置までスクロールしている
     * @param suppressHide 隠してはいけない状態（検索ボックスにフォーカス中など）
     * @param nowMs        現在時刻（単調増加するミリ秒）
     */
    public Action onScroll(float deltaPx, boolean atTop, boolean canHide,
                           boolean suppressHide, long nowMs) {
        if (atTop) {
            accumPx = 0f;
            if (hidden) {
                hidden = false;
                lastToggleMs = nowMs;
                return Action.SHOW;
            }
            return Action.NONE;
        }
        if (nowMs - lastToggleMs < cooldownMs) {
            // 開閉直後の移動量は数えない（蓄積もしない）。
            accumPx = 0f;
            return Action.NONE;
        }
        if (deltaPx == 0f) return Action.NONE;
        // 方向が変わったら、それまでの蓄積は捨てる。
        if ((deltaPx > 0f && accumPx < 0f)
                || (deltaPx < 0f && accumPx > 0f)) {
            accumPx = 0f;
        }
        accumPx += deltaPx;
        if (!hidden) {
            if (canHide && !suppressHide && accumPx >= hideThresholdPx) {
                hidden = true;
                accumPx = 0f;
                lastToggleMs = nowMs;
                return Action.HIDE;
            }
        } else {
            if (accumPx <= -showThresholdPx) {
                hidden = false;
                accumPx = 0f;
                lastToggleMs = nowMs;
                return Action.SHOW;
            }
        }
        return Action.NONE;
    }
}
