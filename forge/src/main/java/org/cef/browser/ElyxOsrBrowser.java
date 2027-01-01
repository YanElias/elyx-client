package org.cef.browser;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;

import org.cef.CefClient;
import org.cef.callback.CefDragData;
import org.cef.handler.CefRenderHandler;
import org.cef.handler.CefScreenInfo;

/**
 * Minimal JCEF off-screen renderer used by the ELYX in-game interface.
 *
 * Extends the package-private CefBrowser_N (JCEF's own OSR browser uses JOGL
 * and requires an AWT GLCanvas, which is not usable from Minecraft/LWJGL 2).
 * Painted BGRA frames are copied synchronously out of CEF's native buffer so
 * the Minecraft render thread can upload them to an OpenGL texture later.
 *
 * Only the area changed since the previous upload is staged for the render
 * thread, which avoids copying and uploading a full 1080p buffer on every
 * hover/animation repaint while keeping the frame pixel-identical.
 */
public final class ElyxOsrBrowser extends CefBrowser_N implements CefRenderHandler {
    private static final Field SCANCODE_FIELD = findScancodeField();

    private final Object frameLock = new Object();
    private final Component eventSource = new Component() { };
    private final OsrFrame mainFrame = new OsrFrame();
    private final OsrFrame popupFrame = new OsrFrame();

    private int viewWidth;
    private int viewHeight;

    private Rectangle popupRect;
    private boolean popupVisible;

    private volatile boolean disposed;
    private volatile long mainPaintedSequence;
    private volatile long popupPaintedSequence;

    /**
     * Holds the last complete BGRA frame in a byte[] (so CEF can paint partial
     * dirty rectangles cheaply) and stages only the dirty region into a direct
     * buffer for the next GL upload. All mutable fields are guarded by the
     * enclosing browser's frameLock.
     */
    private static final class OsrFrame {
        private byte[] pixels;
        private int width;
        private int height;
        private long sequence;
        private boolean hasFrame;
        private ByteBuffer uploadBuffer;
        private long lastPreparedSequence;

        private boolean dirtyFull = true;
        private int dirtyX0;
        private int dirtyY0;
        private int dirtyX1;
        private int dirtyY1;

        void writeFull(ByteBuffer source, int sourceWidth, int sourceHeight) {
            int size = sourceWidth * sourceHeight * 4;
            if (pixels == null || pixels.length != size || width != sourceWidth
                    || height != sourceHeight) {
                pixels = new byte[size];
                width = sourceWidth;
                height = sourceHeight;
            }
            copyFullBuffer(source, pixels, size);
            dirtyFull = true;
            hasFrame = true;
            sequence++;
        }

        void writeDirty(ByteBuffer source, int sourceWidth, int sourceHeight,
                Rectangle[] dirtyRects) {
            copyDirtyRects(source, pixels, sourceWidth, sourceHeight, dirtyRects);
            for (Rectangle rect : dirtyRects) {
                if (rect == null || rect.width <= 0 || rect.height <= 0) {
                    continue;
                }
                int x0 = Math.max(0, rect.x);
                int y0 = Math.max(0, rect.y);
                int x1 = Math.min(sourceWidth, rect.x + rect.width);
                int y1 = Math.min(sourceHeight, rect.y + rect.height);
                if (x0 < x1 && y0 < y1) {
                    markDirty(x0, y0, x1, y1);
                }
            }
            hasFrame = true;
            sequence++;
        }

        private void markDirty(int x0, int y0, int x1, int y1) {
            if (dirtyFull) {
                return;
            }
            if (dirtyX1 <= dirtyX0 || dirtyY1 <= dirtyY0) {
                dirtyX0 = x0;
                dirtyY0 = y0;
                dirtyX1 = x1;
                dirtyY1 = y1;
                return;
            }
            if (x0 < dirtyX0) {
                dirtyX0 = x0;
            }
            if (y0 < dirtyY0) {
                dirtyY0 = y0;
            }
            if (x1 > dirtyX1) {
                dirtyX1 = x1;
            }
            if (y1 > dirtyY1) {
                dirtyY1 = y1;
            }
        }

        /**
         * Stages the newest frame for upload. meta receives
         * [textureWidth, textureHeight, x, y, regionWidth, regionHeight].
         * A regionWidth/Height of 0 means the sequence advanced without any
         * pixel changes, so the caller only has to remember the new sequence.
         */
        long prepare(long knownSequence, int[] meta) {
            if (!hasFrame || pixels == null || width <= 0 || height <= 0) {
                return 0L;
            }
            if (sequence == knownSequence) {
                return 0L;
            }
            boolean hasDirty = dirtyX1 > dirtyX0 && dirtyY1 > dirtyY0;
            boolean full = dirtyFull || knownSequence != lastPreparedSequence;
            meta[0] = width;
            meta[1] = height;
            if (!full && !hasDirty) {
                // CEF advanced the frame sequence without changing pixels.
                meta[2] = 0;
                meta[3] = 0;
                meta[4] = 0;
                meta[5] = 0;
                lastPreparedSequence = sequence;
                return sequence;
            }
            int x;
            int y;
            int regionWidth;
            int regionHeight;
            if (full) {
                x = 0;
                y = 0;
                regionWidth = width;
                regionHeight = height;
            } else {
                x = Math.max(0, Math.min(width, dirtyX0));
                y = Math.max(0, Math.min(height, dirtyY0));
                int x1 = Math.max(x, Math.min(width, dirtyX1));
                int y1 = Math.max(y, Math.min(height, dirtyY1));
                regionWidth = x1 - x;
                regionHeight = y1 - y;
            }

            meta[2] = x;
            meta[3] = y;
            meta[4] = regionWidth;
            meta[5] = regionHeight;

            if (regionWidth > 0 && regionHeight > 0) {
                int regionBytes = regionWidth * regionHeight * 4;
                if (uploadBuffer == null || uploadBuffer.capacity() < regionBytes) {
                    uploadBuffer = ByteBuffer.allocateDirect(regionBytes);
                }
                uploadBuffer.clear();
                if (full) {
                    uploadBuffer.put(pixels, 0, regionBytes);
                } else {
                    int rowBytes = regionWidth * 4;
                    for (int row = 0; row < regionHeight; row++) {
                        int sourceOffset = ((y + row) * width + x) * 4;
                        uploadBuffer.put(pixels, sourceOffset, rowBytes);
                    }
                }
                uploadBuffer.flip();
            }

            lastPreparedSequence = sequence;
            dirtyFull = false;
            dirtyX0 = 0;
            dirtyY0 = 0;
            dirtyX1 = 0;
            dirtyY1 = 0;
            return sequence;
        }

        void reset() {
            pixels = null;
            width = 0;
            height = 0;
            hasFrame = false;
            dirtyFull = true;
            dirtyX0 = 0;
            dirtyY0 = 0;
            dirtyX1 = 0;
            dirtyY1 = 0;
            lastPreparedSequence = 0L;
            sequence++;
        }

        void release() {
            pixels = null;
            uploadBuffer = null;
            width = 0;
            height = 0;
            hasFrame = false;
            dirtyFull = true;
            dirtyX0 = 0;
            dirtyY0 = 0;
            dirtyX1 = 0;
            dirtyY1 = 0;
            lastPreparedSequence = 0L;
        }

        ByteBuffer uploadBuffer() {
            return uploadBuffer;
        }
    }

    private ElyxOsrBrowser(CefClient client, String url, int width, int height) {
        super(client, url, null, null, null, null);
        this.viewWidth = Math.max(1, width);
        this.viewHeight = Math.max(1, height);
    }

    public static ElyxOsrBrowser create(CefClient client, String url, int width, int height) {
        final int w = Math.max(1, width);
        final int h = Math.max(1, height);
        ElyxOsrBrowser browser = new ElyxOsrBrowser(client, url, w, h);
        browser.createBrowser(browser.getClient(), 0L, browser.getUrl(), true, true, null,
            browser.getRequestContext());
        browser.wasResized(w, h);
        browser.invalidate();
        return browser;
    }

    private static Field findScancodeField() {
        try {
            Field field = KeyEvent.class.getDeclaredField("scancode");
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void setScancode(KeyEvent event, int scancode) {
        if (SCANCODE_FIELD != null) {
            try {
                SCANCODE_FIELD.setLong(event, scancode & 0xFFFFFFFFL);
            } catch (Throwable ignored) {
                // Input still works with the AWT key code on platforms that do not expose it.
            }
        }
    }

    public int getViewWidth() {
        synchronized (frameLock) {
            return viewWidth;
        }
    }

    public int getViewHeight() {
        synchronized (frameLock) {
            return viewHeight;
        }
    }

    public void setViewSize(int width, int height) {
        if (width <= 0 || height <= 0 || disposed) {
            return;
        }
        boolean changed;
        synchronized (frameLock) {
            changed = width != viewWidth || height != viewHeight;
            if (changed) {
                viewWidth = width;
                viewHeight = height;
            }
        }
        if (changed) {
            wasResized(width, height);
            invalidate();
        }
    }

    public void requestRepaint() {
        if (!disposed) {
            invalidate();
        }
    }

    /**
     * Stages the newest main frame (if any) into the upload buffer.
     * Returns 0 when there is nothing new; otherwise meta receives
     * [textureWidth, textureHeight, x, y, regionWidth, regionHeight].
     */
    public long prepareFrame(long knownSequence, int[] meta) {
        synchronized (frameLock) {
            if (disposed) {
                return 0L;
            }
            return mainFrame.prepare(knownSequence, meta);
        }
    }

    public ByteBuffer getUploadBuffer() {
        synchronized (frameLock) {
            return mainFrame.uploadBuffer();
        }
    }

    /** Stages the newest popup frame (e.g. an open select menu) if visible. */
    public long preparePopupFrame(long knownSequence, int[] meta) {
        synchronized (frameLock) {
            if (disposed || !popupVisible || popupRect == null) {
                return 0L;
            }
            return popupFrame.prepare(knownSequence, meta);
        }
    }

    public ByteBuffer getPopupUploadBuffer() {
        synchronized (frameLock) {
            return popupFrame.uploadBuffer();
        }
    }

    public boolean isPopupVisible() {
        synchronized (frameLock) {
            return popupVisible;
        }
    }

    public Rectangle getPopupRect() {
        synchronized (frameLock) {
            return popupRect == null ? null : new Rectangle(popupRect);
        }
    }

    /**
     * Copies popup geometry without allocating. Returns false when no popup
     * is currently visible.
     */
    public boolean getPopupGeometry(Rectangle outRect, int[] outViewSize) {
        synchronized (frameLock) {
            if (disposed || !popupVisible || popupRect == null) {
                return false;
            }
            outRect.setBounds(popupRect);
            outViewSize[0] = viewWidth;
            outViewSize[1] = viewHeight;
            return true;
        }
    }

    public long getMainPaintedSequence() {
        return mainPaintedSequence;
    }

    public long getPopupPaintedSequence() {
        return popupPaintedSequence;
    }

    // ------------------------------------------------------------------
    // Input injection
    // ------------------------------------------------------------------

    public void mouseMoved(int x, int y, int modifiers, boolean dragging) {
        if (disposed) {
            return;
        }
        int id = dragging ? MouseEvent.MOUSE_DRAGGED : MouseEvent.MOUSE_MOVED;
        sendMouseEvent(new MouseEvent(eventSource, id, System.currentTimeMillis(), modifiers,
            x, y, 0, false, MouseEvent.NOBUTTON));
    }

    public void mousePressed(int x, int y, int modifiers, int button, int clickCount) {
        if (disposed) {
            return;
        }
        sendMouseEvent(new MouseEvent(eventSource, MouseEvent.MOUSE_PRESSED,
            System.currentTimeMillis(), modifiers, x, y, Math.max(1, clickCount), false, button));
    }

    public void mouseReleased(int x, int y, int modifiers, int button, int clickCount) {
        if (disposed) {
            return;
        }
        sendMouseEvent(new MouseEvent(eventSource, MouseEvent.MOUSE_RELEASED,
            System.currentTimeMillis(), modifiers, x, y, Math.max(1, clickCount), false, button));
    }

    public void mouseWheel(int x, int y, int modifiers, int wheelRotation) {
        if (disposed) {
            return;
        }
        sendMouseWheelEvent(new MouseWheelEvent(eventSource, MouseEvent.MOUSE_WHEEL,
            System.currentTimeMillis(), modifiers, x, y, 0, false,
            MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, wheelRotation));
    }

    public void keyPressed(int awtKeyCode, int windowsScanCode, char keyChar, int modifiers) {
        if (disposed) {
            return;
        }
        KeyEvent event = new KeyEvent(eventSource, KeyEvent.KEY_PRESSED,
            System.currentTimeMillis(), modifiers, awtKeyCode, keyChar);
        setScancode(event, windowsScanCode);
        sendKeyEvent(event);
    }

    public void keyTyped(int windowsScanCode, char keyChar, int modifiers) {
        if (disposed) {
            return;
        }
        KeyEvent event = new KeyEvent(eventSource, KeyEvent.KEY_TYPED,
            System.currentTimeMillis(), modifiers, KeyEvent.VK_UNDEFINED, keyChar);
        setScancode(event, windowsScanCode);
        sendKeyEvent(event);
    }

    public void keyReleased(int awtKeyCode, int windowsScanCode, char keyChar, int modifiers) {
        if (disposed) {
            return;
        }
        KeyEvent event = new KeyEvent(eventSource, KeyEvent.KEY_RELEASED,
            System.currentTimeMillis(), modifiers, awtKeyCode, keyChar);
        setScancode(event, windowsScanCode);
        sendKeyEvent(event);
    }

    // ------------------------------------------------------------------
    // CefRenderHandler
    // ------------------------------------------------------------------

    @Override
    public CefRenderHandler getRenderHandler() {
        return this;
    }

    @Override
    public Component getUIComponent() {
        return null;
    }

    @Override
    public void createImmediately() {
    }

    @Override
    protected CefBrowser_N createDevToolsBrowser(CefClient client, String url,
            CefRequestContext context, CefBrowser_N parent, Point inspectAt) {
        return null;
    }

    @Override
    public Rectangle getViewRect(CefBrowser browser) {
        synchronized (frameLock) {
            return new Rectangle(0, 0, viewWidth, viewHeight);
        }
    }

    @Override
    public boolean getScreenInfo(CefBrowser browser, CefScreenInfo info) {
        Rectangle rect;
        synchronized (frameLock) {
            rect = new Rectangle(0, 0, viewWidth, viewHeight);
        }
        info.Set(1.0D, 32, 8, false, rect, rect);
        return true;
    }

    @Override
    public Point getScreenPoint(CefBrowser browser, Point viewPoint) {
        return new Point(viewPoint);
    }

    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        synchronized (frameLock) {
            if (disposed) {
                return;
            }
            popupVisible = show;
            if (!show) {
                popupRect = null;
                popupFrame.reset();
                popupPaintedSequence = 0L;
            }
        }
        if (!show) {
            invalidate();
        }
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle size) {
        if (size == null) {
            return;
        }
        synchronized (frameLock) {
            if (disposed) {
                return;
            }
            if (popupRect == null) {
                popupRect = new Rectangle(size);
            } else {
                popupRect.setBounds(size);
            }
        }
    }

    @Override
    public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirtyRects,
            ByteBuffer buffer, int width, int height) {
        if (buffer == null || width <= 0 || height <= 0) {
            return;
        }
        synchronized (frameLock) {
            if (disposed) {
                return;
            }
            if (popup) {
                popupFrame.writeFull(buffer, width, height);
                popupPaintedSequence = popupFrame.sequence;
            } else {
                int size = width * height * 4;
                if (mainFrame.pixels == null || mainFrame.pixels.length != size
                        || mainFrame.width != width || mainFrame.height != height) {
                    mainFrame.writeFull(buffer, width, height);
                } else if (dirtyRects != null && dirtyRects.length > 0
                        && bufferLimit(buffer) >= size) {
                    mainFrame.writeDirty(buffer, width, height, dirtyRects);
                } else {
                    mainFrame.writeFull(buffer, width, height);
                }
                mainPaintedSequence = mainFrame.sequence;
            }
        }
    }

    private static int bufferLimit(ByteBuffer buffer) {
        return buffer.remaining();
    }

    private static void copyFullBuffer(ByteBuffer buffer, byte[] dest, int total) {
        ByteBuffer dup = buffer.duplicate();
        int available = Math.min(total, Math.max(0, buffer.remaining()));
        if (available > 0) {
            dup.position(0);
            dup.get(dest, 0, available);
        }
        if (available < total) {
            java.util.Arrays.fill(dest, available, total, (byte) 0);
        }
    }

    private static void copyDirtyRects(ByteBuffer buffer, byte[] dest, int width, int height,
            Rectangle[] dirtyRects) {
        ByteBuffer dup = buffer.duplicate();
        int limit = dup.limit();
        for (Rectangle rect : dirtyRects) {
            if (rect == null || rect.width <= 0 || rect.height <= 0) {
                continue;
            }
            int startX = Math.max(0, rect.x);
            int startY = Math.max(0, rect.y);
            int endX = Math.min(width, rect.x + rect.width);
            int endY = Math.min(height, rect.y + rect.height);
            if (startX >= endX || startY >= endY) {
                continue;
            }
            int rowBytes = (endX - startX) * 4;
            for (int y = startY; y < endY; y++) {
                int offset = (y * width + startX) * 4;
                if (offset + rowBytes > limit || offset + rowBytes > dest.length) {
                    continue;
                }
                dup.position(offset);
                dup.get(dest, offset, rowBytes);
            }
        }
    }

    @Override
    public void addOnPaintListener(java.util.function.Consumer<CefPaintEvent> listener) {
    }

    @Override
    public void setOnPaintListener(java.util.function.Consumer<CefPaintEvent> listener) {
    }

    @Override
    public void removeOnPaintListener(java.util.function.Consumer<CefPaintEvent> listener) {
    }

    @Override
    public boolean onCursorChange(CefBrowser browser, int cursorType) {
        return false;
    }

    @Override
    public CompletableFuture<BufferedImage> createScreenshot(boolean nativeResolution) {
        return null;
    }

    @Override
    public boolean startDragging(CefBrowser browser, CefDragData dragData, int mask, int x, int y) {
        return false;
    }

    @Override
    public void updateDragCursor(CefBrowser browser, int operation) {
    }

    @Override
    public void close(boolean force) {
        synchronized (frameLock) {
            if (disposed) {
                return;
            }
            disposed = true;
            mainFrame.release();
            popupFrame.release();
            popupRect = null;
            popupVisible = false;
            mainPaintedSequence = 0L;
            popupPaintedSequence = 0L;
        }
        super.close(force);
    }
}
