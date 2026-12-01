import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@heroui/react";
import {
  AudioLines,
  BookOpen,
  CalendarCheck,
  FileText,
  Gauge,
  House,
  LayoutGrid,
  MessageCircle,
  Sparkles,
  Ticket,
  TrendingUp,
  type LucideIcon,
} from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import { useH5NavPages } from "../utils/h5NavConfig";

const PAGE_ICONS: Partial<Record<string, LucideIcon>> = {
  home: House,
  "quota-rules": FileText,
  quality: AudioLines,
  quota: Gauge,
  boost: TrendingUp,
  checkin: CalendarCheck,
  activity: Sparkles,
  redeem: Ticket,
  contact: MessageCircle,
  docs: BookOpen,
};

const CLOSE_ANIMATION_MS = 160;

export default function H5PageMenu() {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  const { pages, visible } = useH5NavPages();

  const [open, setOpen] = useState(false);
  const [mounted, setMounted] = useState(false);
  const [animState, setAnimState] = useState<"closed" | "open">("closed");

  const containerRef = useRef<HTMLDivElement | null>(null);
  const closeTimerRef = useRef<number | null>(null);
  const raf1Ref = useRef<number | null>(null);
  const raf2Ref = useRef<number | null>(null);
  const prevPathRef = useRef(pathname);

  const clearTimers = useCallback(() => {
    if (closeTimerRef.current !== null) {
      window.clearTimeout(closeTimerRef.current);
      closeTimerRef.current = null;
    }
    if (raf1Ref.current !== null) {
      window.cancelAnimationFrame(raf1Ref.current);
      raf1Ref.current = null;
    }
    if (raf2Ref.current !== null) {
      window.cancelAnimationFrame(raf2Ref.current);
      raf2Ref.current = null;
    }
  }, []);

  const openMenu = useCallback(() => {
    clearTimers();
    setOpen(true);
    setMounted(true);
    setAnimState("closed");
    raf1Ref.current = window.requestAnimationFrame(() => {
      raf2Ref.current = window.requestAnimationFrame(() => {
        setAnimState("open");
      });
    });
  }, [clearTimers]);

  const closeMenu = useCallback(() => {
    clearTimers();
    setOpen(false);
    setAnimState("closed");
    closeTimerRef.current = window.setTimeout(() => {
      setMounted(false);
      closeTimerRef.current = null;
    }, CLOSE_ANIMATION_MS);
  }, [clearTimers]);

  const toggleMenu = useCallback(() => {
    if (open) {
      closeMenu();
    } else {
      openMenu();
    }
  }, [open, openMenu, closeMenu]);

  useEffect(() => () => clearTimers(), [clearTimers]);

  useEffect(() => {
    if (!visible) {
      clearTimers();
      setOpen(false);
      setMounted(false);
      setAnimState("closed");
    }
  }, [visible, clearTimers]);

  useEffect(() => {
    if (prevPathRef.current !== pathname) {
      prevPathRef.current = pathname;
      if (open || mounted) {
        closeMenu();
      }
    }
  }, [pathname, open, mounted, closeMenu]);

  useEffect(() => {
    if (!mounted) return;
    const onPointerDown = (event: PointerEvent) => {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        closeMenu();
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        closeMenu();
      }
    };
    document.addEventListener("pointerdown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [mounted, closeMenu]);

  if (!visible) {
    return null;
  }

  return (
    <div ref={containerRef} className="relative shrink-0">
      <Button
        isIconOnly
        size="sm"
        variant="ghost"
        aria-label="切换页面"
        aria-expanded={open}
        aria-haspopup="menu"
        onPress={toggleMenu}
        className="size-11 shrink-0 rounded-full text-foreground"
      >
        <LayoutGrid className="size-5" aria-hidden />
      </Button>

      {mounted ? (
        <div
          role="menu"
          aria-label="业务页面导航"
          data-state={animState}
          className="h5-nav-card absolute right-0 top-[calc(100%+6px)] z-50 w-52 max-w-[calc(100vw-24px)] overflow-hidden rounded-2xl p-1.5"
        >
          <div className="flex max-h-[min(65dvh,420px)] flex-col gap-0.5 overflow-y-auto">
            {pages.map((page) => {
              const Icon = PAGE_ICONS[page.key] ?? FileText;
              const current = page.path === pathname;
              return (
                <button
                  key={page.key}
                  type="button"
                  role="menuitem"
                  aria-current={current ? "page" : undefined}
                  onClick={() => {
                    closeMenu();
                    if (page.path !== pathname) {
                      const query = new URLSearchParams(search); if(page.path !== "/docs") query.delete("faqKeyword");
                      navigate({ pathname: page.path, search: query.toString() });
                    }
                  }}
                  className={`flex min-h-11 w-full items-center gap-2.5 rounded-xl px-3 py-2 text-left text-[13.5px] transition-colors ${
                    current
                      ? "bg-accent-soft font-semibold text-accent"
                      : "text-foreground active:bg-surface-secondary"
                  }`}
                >
                  <Icon className={`size-4 shrink-0 ${current ? "text-accent" : "text-muted"}`} aria-hidden />
                  <span className="truncate">{page.title}</span>
                </button>
              );
            })}
          </div>
        </div>
      ) : null}
    </div>
  );
}
