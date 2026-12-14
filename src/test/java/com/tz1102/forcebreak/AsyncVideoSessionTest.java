package com.tz1102.forcebreak;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 异步视频解码会话单元测试（覆盖 Cover 裁剪、原生线程卡死零阻塞、活跃度超时兜底及真实 MP4 解码）。
 */
public class AsyncVideoSessionTest {

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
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

    public void testCoverCropAndScaleExtraction() {
        int[] exact = AsyncVideoSession.computeTargetBufferSize(1920, 1080);
        assertEquals(1920, exact[0], "1080p 宽度应保持 1920");
        assertEquals(1080, exact[1], "1080p 高度应保持 1080");

        int[] uhd = AsyncVideoSession.computeTargetBufferSize(3840, 2160);
        assertEquals(1920, uhd[0], "4K 屏应等比封顶缩放到 1920");
        assertEquals(1080, uhd[1], "4K 屏高度应等比封顶缩放到 1080");

        int[] portrait = AsyncVideoSession.computeTargetBufferSize(1080, 1920);
        assertTrue((long) portrait[0] * portrait[1] <= 1920L * 1080L, "竖屏像素上限不得超过 1080p");
        assertTrue(portrait[0] >= 320 && portrait[1] >= 320, "竖屏下限应保持合理清晰度");

        // 构造 8x4 BGRA_PRE（含 8 字节行尾 padding，stride = 8*4 + 8 = 40）：
        // x in [0,1] 或 [6,7] 为红色 (B=0,G=0,R=255,A=255 -> 0xFFFF0000)
        // x in [2..5] 中间正方形为绿色 (B=0,G=255,R=0,A=255 -> 0xFF00FF00)
        int srcW = 8;
        int srcH = 4;
        int stride = srcW * 4 + 8;
        ByteBuffer src = ByteBuffer.allocateDirect(stride * srcH).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < srcH; y++) {
            int rowBase = y * stride;
            for (int x = 0; x < srcW; x++) {
                int argb = (x >= 2 && x <= 5) ? 0xFF00FF00 : 0xFFFF0000;
                src.putInt(rowBase + x * 4, argb);
            }
        }

        // Cover 裁剪到 4x4：srcRatio=2.0 > dstRatio=1.0 -> 裁去左右各 2 列，仅保留中间绿色区域
        int[] outSquare = new int[4 * 4];
        boolean ok = AsyncVideoSession.extractCoverArgbPre(src, srcW, srcH, stride, 4, 4, outSquare);
        assertTrue(ok, "有 padding stride 的 BGRA_PRE Cover 提取应成功");
        for (int i = 0; i < outSquare.length; i++) {
            assertEquals(0xFF00FF00, outSquare[i], "Cover 居中裁剪后所有像素应均为绿色, idx=" + i);
        }

        // 同尺寸紧致 stride（4x4）全蓝检测
        ByteBuffer tight = ByteBuffer.allocateDirect(4 * 4 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 16; i++) {
            tight.putInt(i * 4, 0xFF112233);
        }
        int[] outSame = new int[16];
        assertTrue(AsyncVideoSession.extractCoverArgbPre(tight, 4, 4, 16, 4, 4, outSame), "同尺寸提取应成功");
        assertEquals(0xFF112233, outSame[7], "同尺寸像素值应原样拷贝");
    }

    public void testDeadlockedBackendNeverBlocksCallerAndTriggersLivenessFallback() throws Exception {
        CountDownLatch releaseDeadlocks = new CountDownLatch(1);
        Semaphore permits = new Semaphore(2);

        AsyncVideoSession.BackendFactory deadlockingFactory = (uri, listener) -> new AsyncVideoSession.MediaBackend() {
            private final AtomicBoolean firstFrameSent = new AtomicBoolean(false);

            @Override
            public void openAndPlay() {
                if (firstFrameSent.compareAndSet(false, true)) {
                    // 先送出 1 帧正常画面（匹配最小目标缓冲 320x240），再模拟中途解码停帧且 stop/dispose 死锁
                    int[] frame = new int[320 * 240];
                    java.util.Arrays.fill(frame, 0xFF224466);
                    listener.onFrameReady(frame, 320, 240);
                }
            }

            @Override
            public void seekToStartAndPlay() {
                awaitQuietly(releaseDeadlocks);
            }

            @Override
            public void pause() {
                awaitQuietly(releaseDeadlocks);
            }

            @Override
            public void stopAndDispose() {
                awaitQuietly(releaseDeadlocks);
            }
        };

        try {
            CountDownLatch frameLatch1 = new CountDownLatch(1);
            CountDownLatch stallLatch1 = new CountDownLatch(1);
            AtomicReference<String> stallReason1 = new AtomicReference<>();

            AsyncVideoSession session1 = new AsyncVideoSession(
                    Path.of("dummy1.mp4").toUri(),
                    4, 4,
                    () -> frameLatch1.countDown(),
                    reason -> {
                        stallReason1.set(reason);
                        stallLatch1.countDown();
                    },
                    deadlockingFactory,
                    permits,
                    160L,
                    160L,
                    40L
            );
            session1.start();

            assertTrue(frameLatch1.await(2, TimeUnit.SECONDS), "死锁测试会话应先成功交付首帧");

            long t0 = System.nanoTime();
            session1.pauseAsync();
            long pauseMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            assertTrue(pauseMs < 50, "调用 pauseAsync 必须毫秒级返回且不被死锁后端阻塞, elapsedMs=" + pauseMs);

            // 模拟继续恢复播放状态但后端停帧不产出新帧 -> 活跃度看门狗应在 160ms 后自动触发回退
            session1.resumeLivenessForTest();
            assertTrue(stallLatch1.await(2, TimeUnit.SECONDS), "播放中途停帧超时应触发回退回调");
            assertTrue(stallReason1.get() != null && !stallReason1.get().isBlank(), "回退原因不应为空");

            long tClose0 = System.nanoTime();
            session1.closeAsync();
            long closeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - tClose0);
            assertTrue(closeMs < 50, "调用 closeAsync 必须毫秒级返回且不被 stopAndDispose 死锁阻塞, elapsedMs=" + closeMs);

            // 验证第 2 个死锁会话占用完第 2 个 permit 后，第 3 个会话立即快速失败触发回退，不会无限派生卡死线程
            AsyncVideoSession session2 = new AsyncVideoSession(
                    Path.of("dummy2.mp4").toUri(), 4, 4,
                    () -> {}, r -> {}, deadlockingFactory, permits, 160L, 160L, 40L);
            session2.start();
            Thread.sleep(60);
            session2.closeAsync(); // 会卡在 stopAndDispose 里，占用第 2 个 permit

            CountDownLatch fastRejectLatch = new CountDownLatch(1);
            AsyncVideoSession session3 = new AsyncVideoSession(
                    Path.of("dummy3.mp4").toUri(), 4, 4,
                    () -> {}, r -> fastRejectLatch.countDown(),
                    deadlockingFactory, permits, 5000L, 5000L, 50L);
            session3.start();
            assertTrue(fastRejectLatch.await(1, TimeUnit.SECONDS), "原生管线配额占满时新会话应立即快速回退");
            session3.closeAsync();
        } finally {
            releaseDeadlocks.countDown();
        }
    }

    public void testRealBuiltInMp4HeadlessDecodeAndLoop() throws Exception {
        var uriOpt = SceneMediaResolver.resolveThemeVideoUri(SceneTheme.ANIME_FIREFLY);
        assertTrue(uriOpt.isPresent(), "内置 anime_firefly.mp4 应存在并可解析");

        CountDownLatch multiFrameLatch = new CountDownLatch(3);
        AtomicInteger callbackCount = new AtomicInteger(0);
        AtomicReference<String> errorRef = new AtomicReference<>();

        AsyncVideoSession session = new AsyncVideoSession(
                uriOpt.get(),
                640, 360,
                () -> {
                    callbackCount.incrementAndGet();
                    multiFrameLatch.countDown();
                },
                errorRef::set
        );
        try {
            session.start();
            assertTrue(multiFrameLatch.await(6, TimeUnit.SECONDS),
                    "真实 MP4 应在无 FX UI 线程环境下解码多帧, error=" + errorRef.get());
            assertTrue(errorRef.get() == null, "正常 MP4 解码不应触发错误回退: " + errorRef.get());

            int[] pixels = session.consumeLatestFrame();
            assertTrue(pixels != null && pixels.length == 640 * 360, "消费的视频帧缓冲尺寸应严格匹配 640x360");
            boolean hasNonBlackPixel = false;
            for (int i = 0; i < pixels.length; i += 97) {
                int p = pixels[i];
                if ((p & 0x00FFFFFF) != 0) {
                    hasNonBlackPixel = true;
                    break;
                }
            }
            assertTrue(hasNonBlackPixel, "解码画面应包含真实非全黑视频像素");
            assertTrue(callbackCount.get() >= 3, "应收到多帧通知");
        } finally {
            session.closeAsync();
            assertTrue(session.awaitDisposeForTest(4000), "测试退出前异步视频会话应干净销毁");
        }
    }

    public void testAllSixBuiltInThemeVideosExistAndDecodeCleanly() throws Exception {
        int animeThemeCount = 0;
        for (SceneTheme theme : SceneTheme.concreteThemes()) {
            if (!theme.isAnimeTheme()) {
                continue;
            }
            animeThemeCount++;
            var uriOpt = SceneMediaResolver.resolveThemeVideoUri(theme);
            assertTrue(uriOpt.isPresent(), "内置主题视频应存在: " + theme.getId());

            CountDownLatch frameLatch = new CountDownLatch(2);
            AtomicReference<String> errorRef = new AtomicReference<>();
            AsyncVideoSession session = new AsyncVideoSession(
                    uriOpt.get(),
                    640, 360,
                    frameLatch::countDown,
                    errorRef::set
            );
            try {
                session.start();
                assertTrue(frameLatch.await(6, TimeUnit.SECONDS),
                        theme.getId() + " 应成功解码至少 2 帧, error=" + errorRef.get());
                assertTrue(errorRef.get() == null, theme.getId() + " 不应出错: " + errorRef.get());
                int[] pixels = session.consumeLatestFrame();
                assertTrue(pixels != null && pixels.length == 640 * 360, theme.getId() + " 帧尺寸应为 640x360");
                boolean nonBlack = false;
                for (int i = 0; i < pixels.length; i += 53) {
                    if ((pixels[i] & 0x00FFFFFF) != 0) {
                        nonBlack = true;
                        break;
                    }
                }
                assertTrue(nonBlack, theme.getId() + " 应解码出非全黑画面");
            } finally {
                session.closeAsync();
                assertTrue(session.awaitDisposeForTest(4000), theme.getId() + " 会话应干净销毁");
            }
        }
        assertEquals(6, animeThemeCount, "应覆盖全部 6 套二次元视频主题");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
