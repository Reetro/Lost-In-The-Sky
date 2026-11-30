package com.reetro.lostinthesky.ai.tree;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** The building blocks of behavior trees. */
public final class Behaviors {
    private Behaviors() {
    }

    /** Does the first of these that doesn't fail. Starts from the top every tick, so put the most urgent first. */
    @SafeVarargs
    public static <C> Behavior<C> selector(Behavior<C>... children) {
        return new Group<>(List.of(children), Status.FAILURE);
    }

    /** Does these in order as long as none fails. Starts from the top every tick, so conditions are checked again. */
    @SafeVarargs
    public static <C> Behavior<C> sequence(Behavior<C>... children) {
        return new Group<>(List.of(children), Status.SUCCESS);
    }

    /** Does these one after the other, carrying on where it was: what's done isn't looked at again until all are. */
    @SafeVarargs
    public static <C> Behavior<C> steps(Behavior<C>... children) {
        return new Steps<>(List.of(children));
    }

    /** Does all of these every tick (fly and shoot). Fails if any fails, succeeds once all succeed in the same tick. */
    @SafeVarargs
    public static <C> Behavior<C> parallel(Behavior<C>... children) {
        return new Parallel<>(List.of(children));
    }

    public static <C> Behavior<C> condition(Predicate<? super C> test) {
        return context -> test.test(context) ? Status.SUCCESS : Status.FAILURE;
    }

    /** Something done in a moment: always succeeds. */
    public static <C> Behavior<C> once(Consumer<? super C> action) {
        return context -> {
            action.accept(context);
            return Status.SUCCESS;
        };
    }

    /** Something to keep doing: always running. */
    public static <C> Behavior<C> always(Consumer<? super C> action) {
        return context -> {
            action.accept(context);
            return Status.RUNNING;
        };
    }

    /** Only while the condition holds. */
    public static <C> Behavior<C> when(Predicate<? super C> test, Behavior<C> child) {
        return sequence(condition(test), child);
    }

    /** Selector and sequence: goes through the children until one doesn't answer {@code carryOn}. */
    private static final class Group<C> implements Behavior<C> {
        private final List<Behavior<C>> children;
        private final Status carryOn;
        private int running = -1;

        Group(List<Behavior<C>> children, Status carryOn) {
            this.children = children;
            this.carryOn = carryOn;
        }

        @Override
        public Status tick(C context) {
            for (int i = 0; i < children.size(); i++) {
                Status status = children.get(i).tick(context);
                if (i == running && status != Status.RUNNING) {
                    running = -1; // ended by itself
                }
                if (status != carryOn) {
                    if (running != i) {
                        stop(context);
                    }
                    running = status == Status.RUNNING ? i : -1;
                    return status;
                }
            }
            return carryOn;
        }

        @Override
        public void stop(C context) {
            if (running >= 0) {
                int child = running;
                running = -1;
                children.get(child).stop(context);
            }
        }
    }

    private static final class Steps<C> implements Behavior<C> {
        private final List<Behavior<C>> children;
        private int step;
        private boolean running;

        Steps(List<Behavior<C>> children) {
            this.children = children;
        }

        @Override
        public Status tick(C context) {
            while (step < children.size()) {
                Status status = children.get(step).tick(context);
                running = status == Status.RUNNING;
                if (running) {
                    return status;
                }
                if (status == Status.FAILURE) {
                    step = 0;
                    return status;
                }
                step++;
            }
            step = 0;
            return Status.SUCCESS;
        }

        @Override
        public void stop(C context) {
            int child = step;
            step = 0;
            if (running) {
                running = false;
                children.get(child).stop(context);
            }
        }
    }

    private static final class Parallel<C> implements Behavior<C> {
        private final List<Behavior<C>> children;
        private final boolean[] running;

        Parallel(List<Behavior<C>> children) {
            this.children = children;
            running = new boolean[children.size()];
        }

        @Override
        public Status tick(C context) {
            boolean busy = false;
            for (int i = 0; i < running.length; i++) {
                Status status = children.get(i).tick(context);
                running[i] = status == Status.RUNNING;
                if (status == Status.FAILURE) {
                    stop(context);
                    return status;
                }
                busy |= running[i];
            }
            return busy ? Status.RUNNING : Status.SUCCESS;
        }

        @Override
        public void stop(C context) {
            for (int i = 0; i < running.length; i++) {
                if (running[i]) {
                    running[i] = false;
                    children.get(i).stop(context);
                }
            }
        }
    }
}
