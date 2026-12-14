package com.tz1102.forcebreak;

import com.sun.media.jfxmedia.MediaManager;
import com.sun.media.jfxmedia.MediaPlayer;
import com.sun.media.jfxmedia.control.VideoDataBuffer;
import com.sun.media.jfxmedia.control.VideoFormat;
import com.sun.media.jfxmedia.events.MediaErrorListener;
import com.sun.media.jfxmedia.events.NewFrameEvent;
import com.sun.media.jfxmedia.events.PlayerStateEvent;
import com.sun.media.jfxmedia.events.PlayerStateListener;
import com.sun.media.jfxmedia.events.VideoRendererListener;
import com.sun.media.jfxmedia.locator.Locator;

import java.lang.ref.SoftReference;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 完全脱离 JavaFX Application Thread 的异步视频解码会话：
 * 1. 所有 jfxmedia/gstreamer/DirectShow 打开、循环 seek(0)、暂停、销毁均在独立后台守护线程执行，
 *    UI 线程永不触碰原生媒体锁；
 * 2. 通过无锁三缓冲 int[]（ARGB_PRE）向 PixelBuffer 推送帧数据；
 * 3. 全局最多允许 2 条原生解码管线同时存在（含卡死未退出者），配额耗尽立即快速回退动态画卷；
 * 4. 后台持续活跃度看门狗实时监测首帧超时与播放/循环期停帧，自动无缝回退。
 */
public final class AsyncVideoSession {

    private static final int MAX_BUFFER_PIXELS = 1920 * 1080;
    private static final int MAX_ACTIVE_NATIVE_PIPELINES = 2;
    private static final long DEFAULT_FIRST_FRAME_TIMEOUT_MS = 3_800L;
    private static final long DEFAULT_STALL_TIMEOUT_MS = 2_600L;
    private static final long DEFAULT_LIVENESS_POLL_MS = 250L;

    private static final Semaphore GLOBAL_NATIVE_PERMITS = new Semaphore(MAX_ACTIVE_NATIVE_PIPELINES);
    private static final AtomicLong SESSION_COUNTER = new AtomicLong(0L);
    private static final AtomicBoolean FX_PLATFORM_CHECKED = new AtomicBoolean(false);
    private static final ScheduledExecutorService LIVENESS_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "forcebreak-video-liveness");
        t.setDaemon(true);
        return t;
    });

    interface MediaBackend {
        void openAndPlay() throws Exception;

        void seekToStartAndPlay();

        void pause();

        void stopAndDispose();
    }

    interface BackendListener {
        void onFrameReady(int[] pixels, int width, int height);

        void onEndOfMedia();

        void onError(String message);
    }

    interface BackendFactory {
        MediaBackend create(URI uri, BackendListener listener);
    }

    private enum Command {
        OPEN_AND_PLAY,
        SEEK_ZERO_AND_PLAY,
        PAUSE,
        RESUME,
        CLOSE
    }

    private final long sessionId = SESSION_COUNTER.incrementAndGet();
    private final URI videoUri;
    private final int targetWidth;
    private final int targetHeight;
    private final Runnable onFrameAvailable;
    private final Consumer<String> onStallOrError;
    private final BackendFactory backendFactory;
    private final Semaphore nativePermits;
    private final long firstFrameTimeoutNs;
    private final long stallTimeoutNs;
    private final long livenessPollMs;

    private final BlockingQueue<Command> commandQueue = new LinkedBlockingQueue<>();
    private final AtomicReference<int[]> readyFrame = new AtomicReference<>();
    private final AtomicReference<int[]> recycleFrame = new AtomicReference<>();

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean errorSignaled = new AtomicBoolean(false);
    private final AtomicBoolean firstFrameDelivered = new AtomicBoolean(false);
    private final AtomicInteger deliveredFrameCount = new AtomicInteger(0);
    private final java.util.concurrent.CountDownLatch disposeCompleteLatch = new java.util.concurrent.CountDownLatch(1);

    private volatile long startNano;
    private volatile long lastFrameNano;
    private volatile ScheduledFuture<?> livenessFuture;

    public AsyncVideoSession(
            URI videoUri,
            double stageWidth,
            double stageHeight,
            Runnable onFrameAvailable,
            Consumer<String> onStallOrError
    ) {
        this(videoUri, stageWidth, stageHeight, onFrameAvailable, onStallOrError,
                null, GLOBAL_NATIVE_PERMITS,
                DEFAULT_FIRST_FRAME_TIMEOUT_MS, DEFAULT_STALL_TIMEOUT_MS, DEFAULT_LIVENESS_POLL_MS);
    }

    AsyncVideoSession(
            URI videoUri,
            double stageWidth,
            double stageHeight,
            Runnable onFrameAvailable,
            Consumer<String> onStallOrError,
            BackendFactory backendFactory,
            Semaphore nativePermits,
            long firstFrameTimeoutMs,
            long stallTimeoutMs,
            long livenessPollMs
    ) {
        this.videoUri = Objects.requireNonNull(videoUri, "videoUri");
        int[] dims = computeTargetBufferSize(stageWidth, stageHeight);
        this.targetWidth = dims[0];
        this.targetHeight = dims[1];
        this.onFrameAvailable = Objects.requireNonNull(onFrameAvailable, "onFrameAvailable");
        this.onStallOrError = Objects.requireNonNull(onStallOrError, "onStallOrError");
        this.nativePermits = Objects.requireNonNull(nativePermits, "nativePermits");
        this.firstFrameTimeoutNs = TimeUnit.MILLISECONDS.toNanos(Math.max(40L, firstFrameTimeoutMs));
        this.stallTimeoutNs = TimeUnit.MILLISECONDS.toNanos(Math.max(40L, stallTimeoutMs));
        this.livenessPollMs = Math.max(15L, livenessPollMs);
        this.backendFactory = backendFactory != null
                ? backendFactory
                : (uri, listener) -> new JfxMediaBackend(
                        uri, this.targetWidth, this.targetHeight,
                        this::borrowBuffer, this::recycleUnusedBuffer,
                        this.closed::get, listener);
    }

    public int getTargetWidth() {
        return targetWidth;
    }

    public int getTargetHeight() {
        return targetHeight;
    }

    public int getDeliveredFrameCount() {
        return deliveredFrameCount.get();
    }

    public void start() {
        if (!started.compareAndSet(false, true) || closed.get()) {
            return;
        }
        if (!nativePermits.tryAcquire()) {
            disposeCompleteLatch.countDown();
            signalFailureAndClose("原生视频管线配额已满，自动切换动态画卷");
            return;
        }
        long now = System.nanoTime();
        this.startNano = now;
        this.lastFrameNano = now;

        Thread worker = new Thread(this::runWorkerLoop, "forcebreak-video-worker-" + sessionId);
        worker.setDaemon(true);
        worker.start();

        commandQueue.offer(Command.OPEN_AND_PLAY);
        livenessFuture = LIVENESS_EXECUTOR.scheduleAtFixedRate(
                this::checkLiveness,
                livenessPollMs,
                livenessPollMs,
                TimeUnit.MILLISECONDS
        );
    }

    public void pauseAsync() {
        if (closed.get()) {
            return;
        }
        paused.set(true);
        commandQueue.offer(Command.PAUSE);
    }

    public void resumeAsync() {
        if (closed.get()) {
            return;
        }
        if (paused.compareAndSet(true, false)) {
            lastFrameNano = System.nanoTime();
            commandQueue.offer(Command.RESUME);
        }
    }

    void resumeLivenessForTest() {
        paused.set(false);
        long now = System.nanoTime();
        startNano = now;
        lastFrameNano = now;
    }

    public void closeAsync() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        cancelLivenessFuture();
        if (!started.get()) {
            disposeCompleteLatch.countDown();
        }
        commandQueue.offer(Command.CLOSE);
        readyFrame.set(null);
        recycleFrame.set(null);
    }

    boolean awaitDisposeForTest(long timeoutMs) throws InterruptedException {
        return disposeCompleteLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    public int[] consumeLatestFrame() {
        if (closed.get()) {
            return null;
        }
        return readyFrame.getAndSet(null);
    }

    public void recycleFrameBuffer(int[] buffer) {
        if (buffer != null && !closed.get() && buffer.length == targetWidth * targetHeight) {
            recycleFrame.compareAndSet(null, buffer);
        }
    }

    private int[] borrowBuffer() {
        int[] recycled = recycleFrame.getAndSet(null);
        int expected = targetWidth * targetHeight;
        if (recycled != null && recycled.length == expected) {
            return recycled;
        }
        return new int[expected];
    }

    private void recycleUnusedBuffer(int[] buffer) {
        if (buffer != null && !closed.get()) {
            recycleFrame.compareAndSet(null, buffer);
        }
    }

    private void runWorkerLoop() {
        MediaBackend backend = null;
        try {
            BackendListener listener = new BackendListener() {
                @Override
                public void onFrameReady(int[] pixels, int width, int height) {
                    handleIncomingFrame(pixels, width, height);
                }

                @Override
                public void onEndOfMedia() {
                    if (!closed.get() && !paused.get()) {
                        commandQueue.offer(Command.SEEK_ZERO_AND_PLAY);
                    }
                }

                @Override
                public void onError(String message) {
                    signalFailureAndClose(message != null ? message : "原生视频解码出错");
                }
            };

            backend = backendFactory.create(videoUri, listener);

            while (true) {
                Command cmd = commandQueue.take();
                if (cmd == Command.CLOSE || closed.get()) {
                    break;
                }
                switch (cmd) {
                    case OPEN_AND_PLAY -> {
                        if (!closed.get()) {
                            backend.openAndPlay();
                        }
                    }
                    case SEEK_ZERO_AND_PLAY -> {
                        if (!closed.get() && !paused.get()) {
                            // 清空可能积压的多余 SEEK
                            while (commandQueue.peek() == Command.SEEK_ZERO_AND_PLAY) {
                                commandQueue.poll();
                            }
                            backend.seekToStartAndPlay();
                        }
                    }
                    case PAUSE -> backend.pause();
                    case RESUME -> {
                        if (!closed.get() && !paused.get()) {
                            backend.openAndPlay();
                        }
                    }
                    case CLOSE -> {
                    }
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable ex) {
            signalFailureAndClose("视频解码线程异常: " + ex.getMessage());
        } finally {
            cancelLivenessFuture();
            if (backend != null) {
                try {
                    backend.stopAndDispose();
                } catch (Throwable ignored) {
                }
            }
            // 只有当 stopAndDispose() 真正返回后才归还原生管线许可；若卡死则继续占住配额保护主进程
            disposeCompleteLatch.countDown();
            nativePermits.release();
        }
    }

    private void handleIncomingFrame(int[] pixels, int width, int height) {
        if (closed.get() || paused.get() || pixels == null) {
            recycleUnusedBuffer(pixels);
            return;
        }
        if (width != targetWidth || height != targetHeight || pixels.length != targetWidth * targetHeight) {
            recycleUnusedBuffer(pixels);
            return;
        }
        firstFrameDelivered.set(true);
        lastFrameNano = System.nanoTime();
        deliveredFrameCount.incrementAndGet();

        int[] superseded = readyFrame.getAndSet(pixels);
        if (superseded != null) {
            recycleUnusedBuffer(superseded);
        }
        try {
            onFrameAvailable.run();
        } catch (Exception ignored) {
        }
    }

    private void checkLiveness() {
        if (closed.get() || paused.get()) {
            return;
        }
        long now = System.nanoTime();
        if (!firstFrameDelivered.get()) {
            if (now - startNano > firstFrameTimeoutNs) {
                signalFailureAndClose("视频首帧解码超时，已切换动态画卷");
            }
        } else if (now - lastFrameNano > stallTimeoutNs) {
            signalFailureAndClose("视频流长时间停帧，已切换动态画卷");
        }
    }

    private void cancelLivenessFuture() {
        ScheduledFuture<?> f = livenessFuture;
        if (f != null) {
            f.cancel(false);
            livenessFuture = null;
        }
    }

    private void signalFailureAndClose(String reason) {
        if (!errorSignaled.compareAndSet(false, true)) {
            return;
        }
        closeAsync();
        try {
            onStallOrError.accept(reason);
        } catch (Exception ignored) {
        }
    }

    /**
     * 计算与舞台长宽比一致且总像素封顶为 1920x1080 的解码目标尺寸。
     */
    public static int[] computeTargetBufferSize(double stageWidth, double stageHeight) {
        int w = (int) Math.max(320L, Math.round(stageWidth));
        int h = (int) Math.max(240L, Math.round(stageHeight));
        long pixels = (long) w * h;
        if (pixels <= MAX_BUFFER_PIXELS) {
            return new int[]{w, h};
        }
        double scale = Math.sqrt((double) MAX_BUFFER_PIXELS / (double) pixels);
        int scaledW = Math.max(320, ((int) Math.round(w * scale)) & ~1);
        int scaledH = Math.max(240, ((int) Math.round(h * scale)) & ~1);
        while ((long) scaledW * scaledH > MAX_BUFFER_PIXELS) {
            if (scaledW >= scaledH && scaledW > 320) {
                scaledW -= 2;
            } else if (scaledH > 240) {
                scaledH -= 2;
            } else {
                break;
            }
        }
        return new int[]{scaledW, scaledH};
    }

    private static final class CoverMappingCache {
        final int srcW, srcH, dstW, dstH;
        final int[] xMap;
        final int[] yMap;

        CoverMappingCache(int srcW, int srcH, int dstW, int dstH, int[] xMap, int[] yMap) {
            this.srcW = srcW;
            this.srcH = srcH;
            this.dstW = dstW;
            this.dstH = dstH;
            this.xMap = xMap;
            this.yMap = yMap;
        }
    }

    private static final Map<String, SoftReference<CoverMappingCache>> MAPPING_CACHE = new ConcurrentHashMap<>();

    private static CoverMappingCache getCoverMapping(int srcW, int srcH, int dstW, int dstH) {
        String key = srcW + "x" + srcH + "->" + dstW + "x" + dstH;
        SoftReference<CoverMappingCache> ref = MAPPING_CACHE.get(key);
        CoverMappingCache cached = ref != null ? ref.get() : null;
        if (cached != null) {
            return cached;
        }

        double srcRatio = (double) srcW / srcH;
        double dstRatio = (double) dstW / dstH;
        double cropX;
        double cropY;
        double cropW;
        double cropH;
        if (Math.abs(srcRatio - dstRatio) < 0.001) {
            cropX = 0.0;
            cropY = 0.0;
            cropW = srcW;
            cropH = srcH;
        } else if (srcRatio > dstRatio) {
            cropW = srcH * dstRatio;
            cropH = srcH;
            cropX = (srcW - cropW) * 0.5;
            cropY = 0.0;
        } else {
            cropW = srcW;
            cropH = srcW / dstRatio;
            cropX = 0.0;
            cropY = (srcH - cropH) * 0.5;
        }

        int[] xMap = new int[dstW];
        for (int dx = 0; dx < dstW; dx++) {
            int sx = (int) Math.floor(cropX + (dx + 0.5) * cropW / dstW);
            xMap[dx] = Math.max(0, Math.min(srcW - 1, sx));
        }

        int[] yMap = new int[dstH];
        for (int dy = 0; dy < dstH; dy++) {
            int sy = (int) Math.floor(cropY + (dy + 0.5) * cropH / dstH);
            yMap[dy] = Math.max(0, Math.min(srcH - 1, sy));
        }

        CoverMappingCache built = new CoverMappingCache(srcW, srcH, dstW, dstH, xMap, yMap);
        MAPPING_CACHE.put(key, new SoftReference<>(built));
        return built;
    }

    /**
     * 将 little-endian BGRA_PRE 缓冲按 Cover 居中裁剪与缩放拷贝至 ARGB_PRE int[]。
     */
    static boolean extractCoverArgbPre(
            ByteBuffer srcBgraPre,
            int srcW,
            int srcH,
            int srcStrideBytes,
            int dstW,
            int dstH,
            int[] dstPixels
    ) {
        if (srcBgraPre == null || dstPixels == null
                || srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0
                || srcStrideBytes < srcW * 4
                || dstPixels.length < dstW * dstH) {
            return false;
        }
        int requiredBytes = (srcH - 1) * srcStrideBytes + srcW * 4;
        if (srcBgraPre.capacity() < requiredBytes) {
            return false;
        }

        ByteBuffer dup = srcBgraPre.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (srcW == dstW && srcH == dstH) {
            if (srcStrideBytes == srcW * 4) {
                dup.position(0);
                dup.asIntBuffer().get(dstPixels, 0, dstW * dstH);
                return true;
            }
            for (int y = 0; y < dstH; y++) {
                dup.position(y * srcStrideBytes);
                dup.asIntBuffer().get(dstPixels, y * dstW, dstW);
            }
            return true;
        }

        CoverMappingCache map = getCoverMapping(srcW, srcH, dstW, dstH);
        int[] xMap = map.xMap;
        int[] yMap = map.yMap;
        int[] rowTmp = new int[srcW];
        int lastSrcY = -1;

        for (int dy = 0; dy < dstH; dy++) {
            int sy = yMap[dy];
            if (sy != lastSrcY) {
                dup.position(sy * srcStrideBytes);
                dup.asIntBuffer().get(rowTmp, 0, srcW);
                lastSrcY = sy;
            }
            int dstOffset = dy * dstW;
            for (int dx = 0; dx < dstW; dx++) {
                dstPixels[dstOffset + dx] = rowTmp[xMap[dx]];
            }
        }
        return true;
    }

    /**
     * 基于底层 jfxmedia MediaPlayer（非 JavaFX UI Scene/MediaView 层）的后台原生解码器实现。
     * 注意：NativeMediaPlayer 内部仅保存监听器的 WeakReference，因此本类以字段持有强引用防止 GC 误回收。
     */
    private static final class JfxMediaBackend implements MediaBackend {
        private final URI uri;
        private final int targetW;
        private final int targetH;
        private final java.util.function.Supplier<int[]> bufferSupplier;
        private final Consumer<int[]> unusedBufferRecycler;
        private final BooleanSupplier closedSupplier;
        private final BackendListener listener;

        // 强引用监听器（防止 NativeMediaPlayer WeakReference 在 GC 时失效）
        private final PlayerStateListener stateListener;
        private final VideoRendererListener videoListener;
        private final MediaErrorListener errorListener;

        private MediaPlayer player;
        private boolean opened = false;
        private volatile boolean disposing = false;
        private volatile boolean inFrameCallback = false;

        JfxMediaBackend(
                URI uri,
                int targetW,
                int targetH,
                java.util.function.Supplier<int[]> bufferSupplier,
                Consumer<int[]> unusedBufferRecycler,
                BooleanSupplier closedSupplier,
                BackendListener listener
        ) {
            this.uri = uri;
            this.targetW = targetW;
            this.targetH = targetH;
            this.bufferSupplier = bufferSupplier;
            this.unusedBufferRecycler = unusedBufferRecycler;
            this.closedSupplier = closedSupplier;
            this.listener = listener;

            this.stateListener = new PlayerStateListener() {
                @Override
                public void onReady(PlayerStateEvent event) {
                    if (!closedSupplier.getAsBoolean() && player != null) {
                        player.setMute(true);
                        player.play();
                    }
                }

                @Override
                public void onPlaying(PlayerStateEvent event) {
                }

                @Override
                public void onPause(PlayerStateEvent event) {
                }

                @Override
                public void onStop(PlayerStateEvent event) {
                }

                @Override
                public void onStall(PlayerStateEvent event) {
                }

                @Override
                public void onFinish(PlayerStateEvent event) {
                    if (!closedSupplier.getAsBoolean()) {
                        listener.onEndOfMedia();
                    }
                }

                @Override
                public void onHalt(PlayerStateEvent event) {
                    if (!closedSupplier.getAsBoolean()) {
                        listener.onError(event != null ? event.getMessage() : "媒体管线异常终止");
                    }
                }
            };

            this.videoListener = new VideoRendererListener() {
                @Override
                public void videoFrameUpdated(NewFrameEvent event) {
                    if (disposing || closedSupplier.getAsBoolean() || event == null) {
                        return;
                    }
                    inFrameCallback = true;
                    try {
                        if (disposing || closedSupplier.getAsBoolean()) {
                            return;
                        }
                        VideoDataBuffer frame = event.getFrameData();
                        if (frame == null) {
                            return;
                        }
                        VideoDataBuffer bgra = null;
                        boolean releaseConverted = false;
                        try {
                            if (frame.getFormat() == VideoFormat.BGRA_PRE) {
                                bgra = frame;
                            } else {
                                bgra = frame.convertToFormat(VideoFormat.BGRA_PRE);
                                releaseConverted = (bgra != null && bgra != frame);
                            }
                            if (bgra == null || disposing || closedSupplier.getAsBoolean()) {
                                return;
                            }
                            int srcW = bgra.getWidth();
                            int srcH = bgra.getHeight();
                            int stride = bgra.getStrideForPlane(VideoDataBuffer.PACKED_FORMAT_PLANE);
                            ByteBuffer bb = bgra.getBufferForPlane(VideoDataBuffer.PACKED_FORMAT_PLANE);
                            if (bb == null || srcW <= 0 || srcH <= 0 || stride < srcW * 4) {
                                return;
                            }
                            int[] dst = bufferSupplier.get();
                            if (extractCoverArgbPre(bb, srcW, srcH, stride, targetW, targetH, dst)) {
                                listener.onFrameReady(dst, targetW, targetH);
                            } else {
                                unusedBufferRecycler.accept(dst);
                            }
                        } catch (Throwable ex) {
                            if (!disposing && !closedSupplier.getAsBoolean()) {
                                listener.onError("解码帧提取失败: " + ex.getMessage());
                            }
                        } finally {
                            if (releaseConverted && bgra != null) {
                                bgra.releaseFrame();
                            }
                        }
                    } finally {
                        inFrameCallback = false;
                    }
                }

                @Override
                public void releaseVideoFrames() {
                }
            };

            this.errorListener = (Object source, int errorCode, String message) -> {
                if (!closedSupplier.getAsBoolean()) {
                    listener.onError("媒体错误(" + errorCode + "): " + message);
                }
            };
        }

        @Override
        public void openAndPlay() throws Exception {
            if (closedSupplier.getAsBoolean()) {
                return;
            }
            if (!opened) {
                ensureFxPlatformInitialized();
                opened = true;
                Locator locator = new Locator(uri);
                locator.init();
                MediaPlayer mp = MediaManager.getPlayer(locator);
                if (mp == null) {
                    throw new IllegalStateException("MediaManager 返回空播放器");
                }
                this.player = mp;
                mp.setMute(true);
                mp.addMediaErrorListener(errorListener);
                mp.addMediaPlayerListener(stateListener);
                mp.getVideoRenderControl().addVideoRendererListener(videoListener);
                if (mp.getState() == PlayerStateEvent.PlayerState.READY) {
                    mp.play();
                }
            } else if (player != null) {
                player.setMute(true);
                player.play();
            }
        }

        private static void ensureFxPlatformInitialized() {
            if (!FX_PLATFORM_CHECKED.compareAndSet(false, true)) {
                return;
            }
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            try {
                javafx.application.Platform.startup(() -> {
                    javafx.application.Platform.setImplicitExit(false);
                    latch.countDown();
                });
                latch.await(3, TimeUnit.SECONDS);
            } catch (IllegalStateException alreadyRunning) {
                // 生产环境下 JavaFX 已由 App 启动，此处直接通过
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void seekToStartAndPlay() {
            if (player != null && !closedSupplier.getAsBoolean()) {
                player.seek(0.0);
                PlayerStateEvent.PlayerState st = player.getState();
                if (st != PlayerStateEvent.PlayerState.PLAYING) {
                    player.play();
                }
            }
        }

        @Override
        public void pause() {
            if (player != null) {
                try {
                    player.pause();
                } catch (Exception ignored) {
                }
            }
        }

        @Override
        public void stopAndDispose() {
            disposing = true;
            MediaPlayer mp = player;
            player = null;
            if (mp == null) {
                return;
            }
            try {
                mp.removeMediaPlayerListener(stateListener);
            } catch (Exception ignored) {
            }
            try {
                mp.removeMediaErrorListener(errorListener);
            } catch (Exception ignored) {
            }
            try {
                mp.getVideoRenderControl().removeVideoRendererListener(videoListener);
            } catch (Exception ignored) {
            }
            // 等待正在读取 native VideoDataBuffer 的当前帧回调安全退出，防止 gstDispose 释放并发访问冲突
            long waitStart = System.nanoTime();
            while (inFrameCallback && (System.nanoTime() - waitStart) < TimeUnit.MILLISECONDS.toNanos(120)) {
                Thread.onSpinWait();
            }
            try {
                mp.stop();
            } catch (Exception ignored) {
            }
            try {
                mp.dispose();
            } catch (Exception ignored) {
            }
        }
    }
}
