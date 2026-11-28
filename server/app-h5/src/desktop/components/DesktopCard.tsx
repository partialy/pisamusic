import type { ReactNode } from "react";

type DesktopCardProps = {
  title?: string;
  description?: string;
  actions?: ReactNode;
  interactive?: boolean;
  onClick?: () => void;
  className?: string;
  children: ReactNode;
};

/** 复刻 yixi SettingSection.vue：12px 圆角卡片、18px 内边距、语义化边框与毛玻璃支持 */
export default function DesktopCard({
  title,
  description,
  actions,
  interactive = false,
  onClick,
  className = "",
  children,
}: DesktopCardProps) {
  const interactiveClass = interactive ? "yixi-card--interactive" : "";

  if (interactive && onClick) {
    return (
      <button
        type="button"
        onClick={onClick}
        className={`yixi-card ${interactiveClass} w-full p-[18px] text-left ${className}`}
      >
        {(title || description || actions) && (
          <header className="mb-3.5 flex flex-wrap items-center justify-between gap-3">
            <div className="min-w-0">
              {title ? <h3 className="m-0 text-[15px] font-bold text-[var(--yixi-text-primary)]">{title}</h3> : null}
              {description ? (
                <p className="mt-1 mb-0 text-[12px] leading-relaxed text-[var(--yixi-text-secondary)]">
                  {description}
                </p>
              ) : null}
            </div>
            {actions ? <div className="shrink-0">{actions}</div> : null}
          </header>
        )}
        {children}
      </button>
    );
  }

  return (
    <section className={`yixi-card ${interactiveClass} min-w-0 p-[18px] ${className}`}>
      {(title || description || actions) && (
        <header className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div className="min-w-0">
            {title ? <h3 className="m-0 text-[16px] font-bold text-[var(--yixi-text-primary)]">{title}</h3> : null}
            {description ? (
              <p className="mt-1 mb-0 text-[12.5px] leading-relaxed text-[var(--yixi-text-secondary)]">
                {description}
              </p>
            ) : null}
          </div>
          {actions ? <div className="shrink-0">{actions}</div> : null}
        </header>
      )}
      {children}
    </section>
  );
}
