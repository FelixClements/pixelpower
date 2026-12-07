package app.pixelpower;

import android.view.Choreographer;

/** Physics spring driven by the display frame clock for Material 3 Expressive motion. */
final class Spring implements Choreographer.FrameCallback {
    interface Listener {
        void onSpringUpdate(float value);
    }

    private final Listener listener;
    private final float threshold;
    final float stiffness;
    final float dampingRatio;
    float value;
    float target;
    private float velocity;
    private boolean running;
    private long lastNanos;
    private Runnable endAction;

    Spring(float stiffness, float dampingRatio, float threshold, Listener listener) {
        this.stiffness = stiffness;
        this.dampingRatio = dampingRatio;
        this.threshold = threshold;
        this.listener = listener;
    }

    void animateTo(float to, Runnable onEnd) {
        target = to;
        endAction = onEnd;
        if (!running) {
            running = true;
            lastNanos = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    void animateTo(float to) {
        animateTo(to, null);
    }

    void snapTo(float to) {
        cancel();
        value = to;
        target = to;
        velocity = 0;
        listener.onSpringUpdate(value);
    }

    void cancel() {
        if (running) {
            running = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }
        endAction = null;
    }

    @Override
    public void doFrame(long nanos) {
        if (!running) {
            return;
        }
        if (lastNanos == 0) {
            lastNanos = nanos - 8_000_000L;
        }
        float dt = Math.min((nanos - lastNanos) / 1e9f, 0.05f);
        lastNanos = nanos;
        float damping = 2f * dampingRatio * (float) Math.sqrt(stiffness);
        int steps = Math.max(1, (int) Math.ceil(dt / 0.001f));
        float h = dt / steps;
        for (int i = 0; i < steps; i++) {
            float a = -stiffness * (value - target) - damping * velocity;
            velocity += a * h;
            value += velocity * h;
        }
        if (Math.abs(value - target) < threshold && Math.abs(velocity) < threshold * 20) {
            value = target;
            velocity = 0;
            running = false;
            listener.onSpringUpdate(value);
            Runnable end = endAction;
            endAction = null;
            if (end != null) {
                end.run();
            }
            return;
        }
        listener.onSpringUpdate(value);
        Choreographer.getInstance().postFrameCallback(this);
    }
}
