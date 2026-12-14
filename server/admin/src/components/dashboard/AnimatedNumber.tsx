import { useEffect, useRef, useState } from "react";

export interface AnimatedNumberProps {
  value: number;
  duration?: number;
  delay?: number;
  className?: string;
  format?: (value: number) => string;
}

const defaultFormatter = new Intl.NumberFormat("zh-CN");
const defaultFormat = (val: number) => defaultFormatter.format(Math.round(val));

function easeOutExpo(t: number): number {
  return t >= 1 ? 1 : 1 - Math.pow(2, -10 * t);
}

export default function AnimatedNumber({
  value,
  duration = 680,
  delay = 0,
  className,
  format = defaultFormat,
}: AnimatedNumberProps) {
  const safeTarget = Number.isFinite(value) ? Math.round(value) : 0;
  const reducedMotionRef = useRef(
    typeof window !== "undefined" &&
      (window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false),
  );
  const fromRef = useRef<number>(reducedMotionRef.current ? safeTarget : 0);
  const mountedRef = useRef(false);
  const [display, setDisplay] = useState<number>(() =>
    reducedMotionRef.current ? safeTarget : 0,
  );

  useEffect(() => {
    const startVal = fromRef.current;
    if (reducedMotionRef.current || startVal === safeTarget) {
      fromRef.current = safeTarget;
      setDisplay(safeTarget);
      mountedRef.current = true;
      return;
    }

    const isInitial = !mountedRef.current;
    mountedRef.current = true;
    const effectiveDelay = isInitial ? Math.max(0, delay) : 0;
    const effectiveDuration = isInitial ? duration : Math.min(duration, 520);
    const startTime = performance.now();
    let rafId = 0;

    const tick = (now: number) => {
      const elapsed = now - startTime - effectiveDelay;
      if (elapsed < 0) {
        rafId = requestAnimationFrame(tick);
        return;
      }
      const progress = Math.min(1, elapsed / Math.max(1, effectiveDuration));
      const eased = easeOutExpo(progress);
      const current = Math.round(startVal + (safeTarget - startVal) * eased);
      fromRef.current = current;
      setDisplay(current);

      if (progress < 1) {
        rafId = requestAnimationFrame(tick);
      } else {
        fromRef.current = safeTarget;
        setDisplay(safeTarget);
      }
    };

    rafId = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(rafId);
  }, [safeTarget, duration, delay]);

  return <span className={className}>{format(display)}</span>;
}
