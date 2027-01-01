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
 */
public final class ElyxOsrBrowser extends CefBrowser_N implements CefRenderHandler {
    private static final Field SCANCODE_FIELD = findScancodeField();

    private final Object frameLock = new Object();
    private final Component eventSource = new Component() { };

    private int viewWidth;
    private int viewHeight;

    private byte[] pixels;
    private int frameWidth;
    private int frameHeight;
    private long frameSequence;
    private boolean hasFrame;
    private ByteBuffer uploadBuffer;

    private byte[] popupPixels;
    private int popupWidth;
    private int popupHeight;
    private long popupSequence;
    private Rectangle popupRect;
    private boolean popupVisible;
    private ByteBuffer popupUploadBuffer;

    private volatile boolean disposed;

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

    /** Copies the newest main frame (if any) into the internal direct buffer. */
    public long prepareFrame(long knownSequence, int[] sizeOut) {
        synchronized (frameLock) {
            if (!hasFrame || pixels == null || frameWidth <= 0 || frameHeight <= 0
                || frameSequence == knownSequence) {
                return 0L;
            }
            int size = frameWidth * frameHeight * 4;
            if (uploadBuffer == null || uploadBuffer.capacity() < size) {
                uploadBuffer = ByteBuffer.allocateDirect(size);
            }
            uploadBuffer.clear();
            uploadBuffer.put(pixels, 0, size);
            uploadBuffer.flip();
            sizeOut[0] = frameWidth;
            sizeOut[1] = frameHeight;
            return frameSequence;
        }
    }

    public ByteBuffer getUploadBuffer() {
        synchronized (frameLock) {
            return uploadBuffer;
        }
    }

    /** Copies the newest popup frame (e.g. an open select menu) if visible. */
    public long preparePopupFrame(long knownSequence, int[] sizeOut) {
        synchronized (frameLock) {
            if (!popupVisible || popupPixels == null || popupWidth <= 0 || popupHeight <= 0
                || popupRect == null || popupSequence == knownSequence) {
                return 0L;
            }
            int size = popupWidth * popupHeight * 4;
            if (popupUploadBuffer == null || popupUploadBuffer.capacity() < size) {
                popupUploadBuffer = ByteBuffer.allocateDirect(size);
            }
            popupUploadBuffer.clear();
            popupUploadBuffer.put(popupPixels, 0, size);
            popupUploadBuffer.flip();
            sizeOut[0] = popupWidth;
            sizeOut[1] = popupHeight;
            return popupSequence;
        }
    }

    public ByteBuffer getPopupUploadBuffer() {
        synchronized (frameLock) {
            return popupUploadBuffer;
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
            popupVisible = show;
            if (!show) {
                popupRect = null;
                popupPixels = null;
                popupSequence++;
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
            popupRect = new Rectangle(size);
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
                copyPopupFrame(buffer, width, height);
            } else {
                copyMainFrame(buffer, width, height, dirtyRects);
            }
        }
    }

    private void copyMainFrame(ByteBuffer buffer, int width, int height, Rectangle[] dirtyRects) {
        int size = width * height * 4;
        boolean resized = pixels == null || pixels.length != size
            || frameWidth != width || frameHeight != height;
        if (resized) {
            pixels = new byte[size];
            frameWidth = width;
            frameHeight = height;
            copyFullBuffer(buffer, pixels, size);
        } else if (dirtyRects != null && dirtyRects.length > 0 && bufferLimit(buffer) >= size) {
            copyDirtyRects(buffer, pixels, width, height, dirtyRects);
        } else {
            copyFullBuffer(buffer, pixels, size);
        }
        hasFrame = true;
        frameSequence++;
    }

    private void copyPopupFrame(ByteBuffer buffer, int width, int height) {
        int size = width * height * 4;
        if (popupPixels == null || popupPixels.length != size
            || popupWidth != width || popupHeight != height) {
            popupPixels = new byte[size];
            popupWidth = width;
            popupHeight = height;
        }
        copyFullBuffer(buffer, popupPixels, size);
        popupSequence++;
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
        disposed = true;
        super.close(force);
    }
}
