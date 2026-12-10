package kz.bulaevo.cargo;

import androidx.annotation.NonNull;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

/** Жизненный цикл для камеры там, где его нет (клавиатура — это сервис, а не экран). */
final class SimpleLifecycle implements LifecycleOwner {
    private final LifecycleRegistry registry;

    SimpleLifecycle() {
        registry = new LifecycleRegistry(this);
        registry.setCurrentState(Lifecycle.State.CREATED);
    }

    void resume() {
        if (registry.getCurrentState() != Lifecycle.State.DESTROYED) {
            registry.setCurrentState(Lifecycle.State.RESUMED);
        }
    }

    void pause() {
        if (registry.getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
            registry.setCurrentState(Lifecycle.State.CREATED);
        }
    }

    void destroy() {
        if (registry.getCurrentState() != Lifecycle.State.DESTROYED) {
            registry.setCurrentState(Lifecycle.State.DESTROYED);
        }
    }

    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return registry;
    }
}
