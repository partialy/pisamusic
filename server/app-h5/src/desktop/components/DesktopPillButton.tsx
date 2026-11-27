import type { ButtonHTMLAttributes, ReactNode } from "react";

type DesktopPillButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: "primary" | "secondary" | "ghost";
  size?: "sm" | "md" | "lg";
  icon?: ReactNode;
  loading?: boolean;
};

const SIZE_CLASSES: Record<NonNullable<DesktopPillButtonProps["size"]>, string> = {
  sm: "h-8 px-3.5 text-[12.5px]",
  md: "h-9 px-4 text-[13px]",
  lg: "h-10 px-5 text-[14px]",
};

export default function DesktopPillButton({
  variant = "secondary",
  size = "md",
  icon,
  loading = false,
  disabled,
  className = "",
  children,
  type = "button",
  ...rest
}: DesktopPillButtonProps) {
  return (
    <button
      type={type}
      disabled={disabled || loading}
      className={`yixi-pill-btn yixi-pill-btn--${variant} ${SIZE_CLASSES[size]} ${className}`}
      {...rest}
    >
      {icon ? <span className="inline-flex shrink-0 items-center">{icon}</span> : null}
      <span>{children}</span>
    </button>
  );
}
