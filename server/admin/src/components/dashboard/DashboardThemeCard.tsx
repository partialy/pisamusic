import type { ReactElement, ReactNode } from "react";
import { Empty } from "antd";
import { ResponsiveContainer } from "recharts";
import AnimatedNumber from "./AnimatedNumber";
import "./dashboard.css";

export type DashboardMetricDelta = {
  current: number;
  previous: number;
};

export type DashboardStripMetric = {
  key: string;
  label: string;
  value?: number;
  dual?: {
    primary: number;
    primarySuffix?: string;
    secondary: number;
    secondarySuffix?: string;
  };
  delta?: DashboardMetricDelta;
  sub?: string;
  isTotal?: boolean;
  onClick?: () => void;
};

export interface DashboardThemeCardProps {
  title: string;
  description?: string;
  accentColor: string;
  extra?: ReactNode;
  metrics: DashboardStripMetric[];
  animBaseDelay?: number;
  legend?: ReactNode;
  chartHint?: string;
  chartHeightClass?: string;
  empty?: boolean;
  emptyText?: string;
  children?: ReactElement | null;
}

function renderDelta(delta?: DashboardMetricDelta) {
  if (!delta) return null;
  if (delta.previous <= 0) {
    if (delta.current <= 0) return <span className="pisa-dash-delta pisa-dash-delta--flat">0%</span>;
    return <span className="pisa-dash-delta pisa-dash-delta--up">+{delta.current}</span>;
  }
  const pct = Math.round(((delta.current - delta.previous) / delta.previous) * 100);
  if (pct > 0) return <span className="pisa-dash-delta pisa-dash-delta--up">+{pct}%</span>;
  if (pct < 0) return <span className="pisa-dash-delta pisa-dash-delta--down">{pct}%</span>;
  return <span className="pisa-dash-delta pisa-dash-delta--flat">0%</span>;
}

export default function DashboardThemeCard({
  title,
  description,
  accentColor,
  extra,
  metrics,
  animBaseDelay = 0,
  legend,
  chartHint,
  chartHeightClass = "h-[230px]",
  empty = false,
  emptyText = "暂无数据",
  children,
}: DashboardThemeCardProps) {
  return (
    <section className="pisa-dash-card">
      <div className="pisa-dash-card-head">
        <div className="pisa-dash-theme-title-group">
          <span className="pisa-dash-accent-bar" style={{ backgroundColor: accentColor }} aria-hidden="true" />
          <h3 className="pisa-dash-card-title">{title}</h3>
          {description ? <span className="pisa-dash-card-desc">{description}</span> : null}
        </div>
        {extra ? <div className="pisa-dash-card-extra">{extra}</div> : null}
      </div>

      <div className="pisa-dash-strip">
        {metrics.map((metric, idx) => {
          const delay = animBaseDelay + idx * 28;
          const cellClass = [
            "pisa-dash-strip-cell",
            metric.isTotal ? "pisa-dash-strip-cell--total" : "",
            metric.onClick ? "pisa-dash-strip-cell--clickable" : "",
          ]
            .filter(Boolean)
            .join(" ");

          const body = (
            <>
              <div className="pisa-dash-strip-top">
                <span className="pisa-dash-strip-label" title={metric.label}>
                  {metric.label}
                </span>
                {renderDelta(metric.delta)}
              </div>

              {metric.dual ? (
                <div className="pisa-dash-strip-dual">
                  <span className="pisa-dash-strip-dual-main">
                    <AnimatedNumber value={metric.dual.primary} delay={delay} />
                    {metric.dual.primarySuffix ? (
                      <span className="pisa-dash-strip-dual-tag">{metric.dual.primarySuffix}</span>
                    ) : null}
                  </span>
                  <span className="pisa-dash-strip-dual-sep">/</span>
                  <span className="pisa-dash-strip-dual-main">
                    <AnimatedNumber value={metric.dual.secondary} delay={delay + 18} />
                    {metric.dual.secondarySuffix ? (
                      <span className="pisa-dash-strip-dual-tag">{metric.dual.secondarySuffix}</span>
                    ) : null}
                  </span>
                </div>
              ) : (
                <div className="pisa-dash-strip-val">
                  <AnimatedNumber value={metric.value ?? 0} delay={delay} />
                </div>
              )}

              {metric.sub ? (
                <div className="pisa-dash-strip-sub" title={metric.sub}>
                  {metric.sub}
                </div>
              ) : null}
            </>
          );

          if (metric.onClick) {
            return (
              <button key={metric.key} type="button" className={cellClass} onClick={metric.onClick}>
                {body}
              </button>
            );
          }

          return (
            <div key={metric.key} className={cellClass}>
              {body}
            </div>
          );
        })}
      </div>

      <div className="pisa-dash-card-body">
        {legend || chartHint ? (
          <div className="pisa-dash-chart-toolbar">
            <div className="pisa-dash-legend">{legend}</div>
            {chartHint ? <span className="pisa-dash-card-desc">{chartHint}</span> : null}
          </div>
        ) : null}

        <div className={`pisa-dash-chart-box ${chartHeightClass}`}>
          {empty || !children ? (
            <div className="pisa-dash-empty-box">
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={emptyText} />
            </div>
          ) : (
            <div className="pisa-dash-chart-inner">
              <ResponsiveContainer width="100%" height="100%" debounce={120}>
                {children}
              </ResponsiveContainer>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
