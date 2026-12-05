package jr.brian.commandpannel.privileged.helper;

import android.os.Bundle;
import android.view.Surface;

/**
 * Interface of the root helper process (see RootHelperMain). Only the Command Panel app (and root) may call it.
 * Never renumber: append new methods at the end and bump HelperProtocol.VERSION.
 */
interface IRootHelper {
    int protocolVersion();

    /** "uid", "pid" (ints), "context" (SELinux label) and "apk" (the APK it runs from, v5) of the helper process. */
    Bundle identity();

    /** Runs a shell command as root. Result keys: "exit" (int, -1 on timeout), "out", "err". */
    Bundle exec(String command, int timeoutMs);

    /** Linear brightness 0..1 of a logical display. */
    float getDisplayBrightness(int displayId);

    /**
     * temporary = true while a slider is being dragged; false commits the value. Returns whether the call went
     * through (v8; void before).
     */
    boolean setDisplayBrightness(int displayId, float brightness, boolean temporary);

    /**
     * Ties the helper's lifetime to the app. When this token's process dies the helper waits HelperProtocol.GRACE_MS
     * for a new client, then (or at once if the app was uninstalled) restores stock if armed and exits (v5).
     */
    void attachClient(IBinder token);

    oneway void shutdown();

    /** Removes a recent task by id via IActivityTaskManager.removeTask (v2). Returns true if removed. */
    boolean removeTask(int taskId);

    /**
     * Mirrors the physical display with layer stack [layerStack] onto [surface] via a root SurfaceControl display,
     * scaling [srcW]x[srcH] into [dstW]x[dstH] (v3). Returns true on success. Replaces any existing mirror.
     */
    boolean startDisplayMirror(in Surface surface, int layerStack, int srcW, int srcH, int dstW, int dstH);

    /** Tears down the display mirror started by startDisplayMirror (v3). */
    void stopDisplayMirror();

    /**
     * Per-task FPS of the game task via IWindowManager.registerTaskFpsCallback (v4). The task is the focused root
     * task if it is a visible standard one, else the top one on [displayId], else the top one on any other display.
     * Keys: "fps" (float, -1 if none), "taskId" (int), "pkg" (String), "displayId" (int), "ageMs" (long, -1 before
     * the first report), "trackedMs" (long, ms since the callback was registered for the task, -1 when it isn't), and from v12
     * "layerFps" (float, counted from the game's layer presents, -1 without a reading), "layerFrames" (int),
     * "panelHz" and "nominalHz" (float, the game display's measured and nominal refresh rates, -1 until measured).
     */
    Bundle taskFps(int displayId);

    /** Unregisters the task FPS callback started by taskFps (v4). */
    void stopTaskFps();

    /** Whether the helper restores the stock assistant once the app is gone for good (v5). */
    void setStockRecoveryArmed(boolean armed);

    /** SurfaceFlinger's global composite counter (txn 1013) over binder, no shell (v5). -1 on failure. */
    long surfaceFlingerFrameCount();

    /**
     * Like startDisplayMirror, but runs alongside the mirrors already started instead of replacing them, so two
     * displays can be captured at once (v6). stopDisplayMirror tears all of them down.
     */
    boolean addDisplayMirror(in Surface surface, int layerStack, int srcW, int srcH, int dstW, int dstH);

    /**
     * Streams 48 kHz 16-bit stereo PCM into [sink] (v7): game audio (what apps play, still heard on the speakers)
     * and/or the mic, mixed. False if no requested source opened. Only the app's uid (or root) may call it.
     */
    boolean startAudioCapture(in ParcelFileDescriptor sink, boolean game, boolean mic);

    /** Stops startAudioCapture and closes its stream (v7). */
    void stopAudioCapture();

    /**
     * Covers display [displayId] with an opaque black SurfaceFlinger layer above everything WindowManager draws,
     * status bar included (v9). Not a window, so apps that hide overlays can't hide it. True once it's up. The layer
     * goes away with the helper process.
     */
    boolean showBlankLayer(int displayId);

    /** Removes the layer showBlankLayer added (v9). True once it's gone. */
    boolean hideBlankLayer(int displayId);

    /** AYN's keyboard screen pin (vendor IWindowManager.getPinScreenMode, v10). -1 when the firmware lacks it. */
    int getPinScreenMode();

    /** Sets that pin (0 = not pinned, v10). True if the call went through. */
    boolean setPinScreenMode(int mode);

    /**
     * Swaps the screens' apps via IActivityTaskManager.moveRootTaskToDisplay (v13): root task [topTaskId] moves to
     * [bottomDisplayId] and [bottomTaskId] to [topDisplayId]. Either id may be -1 to move only the other one. The top
     * screen's task moves last, so it keeps the focus. True when every requested move went through.
     */
    boolean swapDisplayTasks(int topTaskId, int topDisplayId, int bottomTaskId, int bottomDisplayId);

    /**
     * The focused root task via IActivityTaskManager.getFocusedRootTaskInfo (v14), for per-app keyboards. Keys (see
     * FocusedTask): "pkg", "displayId", "activityType", "windowingMode". Empty when there's none.
     */
    Bundle focusedTask();
}
