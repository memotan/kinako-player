package com.kinako.player;

/** HeaderAutoHide の純粋ロジックの JVM テスト。失敗したら exit 1。 */
public final class HeaderAutoHideTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("PASS: " + name);
        } else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    // 本番と同じ比率: 隠す 96 / 出す 260 / クールダウン 350ms
    private static HeaderAutoHide newLogic() {
        return new HeaderAutoHide(96f, 260f, 350);
    }

    public static void main(String[] args) {
        // 下方向に少しスクロールしただけでは隠れない
        HeaderAutoHide a = newLogic();
        check("small scroll down keeps header",
                a.onScroll(50f, false, true, false, 1000)
                        == HeaderAutoHide.Action.NONE && !a.isHidden());

        // 下方向に閾値以上で隠れる（蓄積）
        check("accumulated scroll down hides",
                a.onScroll(50f, false, true, false, 1010)
                        == HeaderAutoHide.Action.HIDE && a.isHidden());

        // 隠れた直後（クールダウン中）に上へ戻しても再表示しない
        check("cooldown blocks immediate show",
                a.onScroll(-500f, false, true, false, 1100)
                        == HeaderAutoHide.Action.NONE && a.isHidden());

        // クールダウン後でも、少し戻しただけでは再表示しない（ヒステリシス）
        check("small scroll up keeps hidden",
                a.onScroll(-100f, false, true, false, 2000)
                        == HeaderAutoHide.Action.NONE && a.isHidden());
        check("one row up keeps hidden",
                a.onScroll(-78f, false, true, false, 2010)
                        == HeaderAutoHide.Action.NONE && a.isHidden());

        // 上方向にしっかりスクロールしたら再表示
        check("large scroll up shows",
                a.onScroll(-100f, false, true, false, 2020)
                        == HeaderAutoHide.Action.SHOW && !a.isHidden());

        // 方向が変わると蓄積は捨てられる（行ったり来たりで開閉しない）
        HeaderAutoHide b = newLogic();
        b.onScroll(90f, false, true, false, 1000);
        b.onScroll(-90f, false, true, false, 1010);
        check("direction change resets accumulation",
                b.onScroll(90f, false, true, false, 1020)
                        == HeaderAutoHide.Action.NONE && !b.isHidden());

        // 小刻みな往復を繰り返しても隠れない
        HeaderAutoHide c = newLogic();
        boolean toggled = false;
        for (int i = 0; i < 50; i++) {
            float d = (i % 2 == 0) ? 60f : -60f;
            if (c.onScroll(d, false, true, false, 1000 + i * 16)
                    != HeaderAutoHide.Action.NONE) {
                toggled = true;
            }
        }
        check("jitter never toggles", !toggled && !c.isHidden());

        // 最上部に戻ったら即座に再表示（クールダウン中でも）
        HeaderAutoHide d = newLogic();
        d.onScroll(200f, false, true, false, 1000);
        check("hidden before top", d.isHidden());
        check("at top shows immediately",
                d.onScroll(-10f, true, false, false, 1050)
                        == HeaderAutoHide.Action.SHOW && !d.isHidden());

        // 最上部付近（canHide=false）ではどれだけ下へ動いても隠れない
        HeaderAutoHide e = newLogic();
        check("near top never hides",
                e.onScroll(500f, false, false, false, 1000)
                        == HeaderAutoHide.Action.NONE && !e.isHidden());

        // 検索フォーカス中（suppressHide）は隠れない
        HeaderAutoHide f = newLogic();
        check("search focus suppresses hide",
                f.onScroll(500f, false, true, true, 1000)
                        == HeaderAutoHide.Action.NONE && !f.isHidden());

        // forceShow で表示に戻り、直後の下スクロールではすぐ隠れない
        HeaderAutoHide g = newLogic();
        g.onScroll(200f, false, true, false, 1000);
        g.forceShow(2000);
        check("forceShow shows", !g.isHidden());
        check("cooldown after forceShow",
                g.onScroll(500f, false, true, false, 2100)
                        == HeaderAutoHide.Action.NONE && !g.isHidden());
        check("hides again after cooldown",
                g.onScroll(200f, false, true, false, 3000)
                        == HeaderAutoHide.Action.HIDE && g.isHidden());

        // 隠れている間にさらに下へスクロールしても何も起きず、
        // その後の上方向の蓄積を邪魔しない
        HeaderAutoHide h = newLogic();
        h.onScroll(200f, false, true, false, 1000);
        check("scroll down while hidden is none",
                h.onScroll(300f, false, true, false, 2000)
                        == HeaderAutoHide.Action.NONE && h.isHidden());
        check("scroll up after that still needs full threshold",
                h.onScroll(-200f, false, true, false, 2010)
                        == HeaderAutoHide.Action.NONE && h.isHidden());
        check("and shows at threshold",
                h.onScroll(-100f, false, true, false, 2020)
                        == HeaderAutoHide.Action.SHOW && !h.isHidden());

        System.out.println("HeaderAutoHideTest: " + passed + " passed, "
                + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
