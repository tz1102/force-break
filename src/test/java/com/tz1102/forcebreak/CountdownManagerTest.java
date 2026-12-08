package com.tz1102.forcebreak;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.function.Consumer;

/**
 * CountdownManager 与主表盘格式化回归测试（零外部依赖 POJO 测试，兼容 Surefire 3.2.5 与 java -ea）。
 */
public class CountdownManagerTest {

    private static final class RecordingListener implements CountdownManager.CountdownListener {
        final List<Integer> ticks = new ArrayList<>();
        final List<Long> showWarningSessions = new ArrayList<>();
        final List<Integer> showWarningSeconds = new ArrayList<>();
        final List<Integer> updateWarningSeconds = new ArrayList<>();
        int dismissCount = 0;
        int lockScreenCount = 0;

        @Override
        public void onTick(int remainingSeconds) {
            ticks.add(remainingSeconds);
        }

        @Override
        public void onShowWarning(long sessionId, int remainingSeconds) {
            showWarningSessions.add(sessionId);
            showWarningSeconds.add(remainingSeconds);
        }

        @Override
        public void onUpdateWarning(long sessionId, int remainingSeconds) {
            updateWarningSeconds.add(remainingSeconds);
        }

        @Override
        public void onDismissWarning() {
            dismissCount++;
        }

        @Override
        public void onLockScreen() {
            lockScreenCount++;
        }

        Integer lastTick() {
            return ticks.isEmpty() ? null : ticks.get(ticks.size() - 1);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) {
            throw new AssertionError(msg);
        }
    }

    private static void flushAll(Queue<Runnable> queue) {
        while (!queue.isEmpty()) {
            queue.poll().run();
        }
    }

    public void testResetDuringWarningDismissesPopupAndInvalidatesStaleDelay() {
        RecordingListener listener = new RecordingListener();
        CountdownManager cm = new CountdownManager(listener, Runnable::run, false);

        long sid1 = cm.startCountdownSeconds(32);
        cm.tickSession(sid1); // 31s
        cm.tickSession(sid1); // 30s -> show warning
        assertEquals(1, listener.showWarningSessions.size(), "30s 时应弹出一次预警");
        assertEquals(sid1, listener.showWarningSessions.get(0), "弹窗会话应绑定 sid1");

        for (int i = 0; i < 7; i++) {
            cm.tickSession(sid1);
        }
        assertEquals(23, cm.getRemainingSeconds(), "倒计时应走到 23s");

        int dismissBeforeReset = listener.dismissCount;
        long sid2 = cm.startCountdown(55);
        assertTrue(sid2 > sid1, "重置后应生成新的 sessionId");
        assertTrue(listener.dismissCount > dismissBeforeReset, "重置必须关闭旧预警弹窗");
        assertEquals(3300, cm.getRemainingSeconds(), "重置后应为 55 分钟（3300 秒）");

        boolean staleDelayResult = cm.addDelay(15, sid1);
        assertFalse(staleDelayResult, "旧弹窗 sid1 的延时点击必须被拒绝");
        assertEquals(3300, cm.getRemainingSeconds(), "被拒绝后新会话时间必须仍为 3300 秒");
    }

    public void testQueuedStaleTickAfterResetCannotReshowPopupOrOverwriteTime() {
        RecordingListener listener = new RecordingListener();
        Queue<Runnable> uiQueue = new ArrayDeque<>();
        CountdownManager cm = new CountdownManager(listener, uiQueue::add, false);

        long sid1 = cm.startCountdownSeconds(31);
        flushAll(uiQueue);

        // 旧会话走到 30s，任务仅入队暂不执行
        cm.tickSession(sid1);
        // 在队列消费前用户重置为 55 分钟
        cm.startCountdown(55);
        flushAll(uiQueue);

        assertEquals(0, listener.showWarningSessions.size(), "旧会话排队中的 30s 弹窗事件必须被拦截");
        assertEquals(Integer.valueOf(3300), listener.lastTick(), "最终 UI 时间必须为 3300 秒");
    }

    public void testDelayDuringWarningAdds15MinutesAndPreventsDoubleDelay() {
        RecordingListener listener = new RecordingListener();
        CountdownManager cm = new CountdownManager(listener, Runnable::run, false);

        long sid1 = cm.startCountdownSeconds(31);
        cm.tickSession(sid1); // 30s
        for (int i = 0; i < 7; i++) {
            cm.tickSession(sid1);
        }
        assertEquals(23, cm.getRemainingSeconds(), "预期停在 23s");

        boolean firstDelay = cm.addDelay(15, sid1);
        assertTrue(firstDelay, "有效预警期的第一次延时应当成功");
        assertEquals(923, cm.getRemainingSeconds(), "23s + 15min 应等于 923s");

        boolean secondDelay = cm.addDelay(15, sid1);
        assertFalse(secondDelay, "同一预警窗口内禁止重复触发第二次延时");
        assertEquals(923, cm.getRemainingSeconds(), "重复延时不得再次增加时间");
    }

    public void testQueuedOldTickCannotOverwriteDelayedTime() {
        RecordingListener listener = new RecordingListener();
        Queue<Runnable> uiQueue = new ArrayDeque<>();
        CountdownManager cm = new CountdownManager(listener, uiQueue::add, false);

        long sid1 = cm.startCountdownSeconds(31);
        flushAll(uiQueue);

        for (int i = 0; i < 8; i++) {
            cm.tickSession(sid1); // 到 23s，相关 tick 暂存于 uiQueue
        }
        assertTrue(cm.addDelay(15, sid1), "在排队 tick 未 flush 时点击延时应成功");
        flushAll(uiQueue);

        assertEquals(Integer.valueOf(923), listener.lastTick(), "迟到的 23s tick 不得覆盖 923s");
    }

    public void testDelayAtLastSecondPreventsLockScreen() {
        RecordingListener listener = new RecordingListener();
        CountdownManager cm = new CountdownManager(listener, Runnable::run, false);

        long sid1 = cm.startCountdownSeconds(31);
        for (int i = 0; i < 30; i++) {
            cm.tickSession(sid1);
        }
        assertEquals(1, cm.getRemainingSeconds(), "预期停在最后 1s");

        assertTrue(cm.addDelay(15, sid1), "1s 时延时应当立即生效");
        assertEquals(901, cm.getRemainingSeconds(), "1s + 15min 应为 901s");

        cm.tickSession(sid1);
        assertEquals(900, cm.getRemainingSeconds(), "延时后下一次 tick 应走至 900s");
        assertEquals(0, listener.lockScreenCount, "延时生效后不得触发锁屏");
    }

    public void testSecondWarningCycleAndLockScreenAfterDelay() {
        RecordingListener listener = new RecordingListener();
        CountdownManager cm = new CountdownManager(listener, Runnable::run, false);

        long sid1 = cm.startCountdownSeconds(31);
        cm.tickSession(sid1); // 30s
        assertEquals(1, listener.showWarningSessions.size(), "首次到达 30s 应弹窗");

        assertTrue(cm.addDelay(15, sid1), "首次延时应成功");
        assertEquals(930, cm.getRemainingSeconds(), "30s + 15min 应为 930s");

        // 走 900 次 tick 回到 30s
        for (int i = 0; i < 900; i++) {
            cm.tickSession(sid1);
        }
        assertEquals(30, cm.getRemainingSeconds(), "应再次到达 30s");
        assertEquals(2, listener.showWarningSessions.size(), "第二次到达 30s 应再次弹窗");

        // 走完最后 30 秒到 0
        int dismissBeforeLock = listener.dismissCount;
        for (int i = 0; i < 30; i++) {
            cm.tickSession(sid1);
        }
        assertEquals(0, cm.getRemainingSeconds(), "最终应归零");
        assertTrue(listener.dismissCount > dismissBeforeLock, "锁屏前应关闭弹窗");
        assertEquals(1, listener.lockScreenCount, "归零后应触发 1 次锁屏");
    }

    public void testFormatCountdownAndTimeDisplayStyleClass() {
        assertEquals("54:21", App.formatCountdown(54 * 60 + 21), "低于 1 小时应格式化为 MM:SS");
        assertEquals("", App.timeDisplayVariantClass("54:21"), "MM:SS 不需要缩小字号样式类");

        assertEquals("01:00:00", App.formatCountdown(3600), "刚好 1 小时应格式化为 HH:MM:SS");
        assertEquals("ink-time-display-long", App.timeDisplayVariantClass("01:00:00"), "8 字符时长应匹配 long 样式类");

        assertEquals("01:08:29", App.formatCountdown(3600 + 8 * 60 + 29), "1 小时 8 分 29 秒格式化校验");
        assertEquals("ink-time-display-long", App.timeDisplayVariantClass("01:08:29"), "01:08:29 应匹配 long 样式类");

        assertEquals("100:00:00", App.formatCountdown(100 * 3600), "100 小时格式化校验");
        assertEquals("ink-time-display-xlong", App.timeDisplayVariantClass("100:00:00"), "9 字符以上应匹配 xlong 样式类");
    }

    public static void main(String[] args) {
        CountdownManagerTest t = new CountdownManagerTest();
        t.testResetDuringWarningDismissesPopupAndInvalidatesStaleDelay();
        t.testQueuedStaleTickAfterResetCannotReshowPopupOrOverwriteTime();
        t.testDelayDuringWarningAdds15MinutesAndPreventsDoubleDelay();
        t.testQueuedOldTickCannotOverwriteDelayedTime();
        t.testDelayAtLastSecondPreventsLockScreen();
        t.testSecondWarningCycleAndLockScreenAfterDelay();
        t.testFormatCountdownAndTimeDisplayStyleClass();
        System.out.println("ALL 7 CountdownManagerTest CASES PASSED");
    }
}
