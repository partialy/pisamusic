import type { ReactElement, ReactNode } from "react";
import { Empty } from "antd";
import { ResponsiveContainer } from "recharts";
import "./dashboard.css";

export interface DashboardTrendCardProps {
  title: string;
  description?: string;
  extra?: ReactNode;
  legend?: ReactNode;
  children?: ReactElement | null;
  heightClass?: string;
  empty?: boolean;
  emptyText?: string;
}

export default function DashboardTrendCard({
  title,
  description,
  extra,
  legend,
  children,
  heightClass = "h-[260px]",
  empty = false,
  emptyText = "暂无数据",
}: DashboardTrendCardProps) {
  return (
    <section className="pisa-dash-card">
      <div className="pisa-dash-card-head">
        <div className="pisa-dash-card-title-wrap">
          <h3 className="pisa-dash-card-title">{title}</h3>
          {description ? <p className="pisa-dash-card-desc">{description}</p> : null}
        </div>
        {extra ? <div className="pisa-dash-card-extra">{extra}</div> : null}
      </div>

      <div className="pisa-dash-card-body">
        {legend ? <div className="pisa-dash-legend">{legend}</div> : null}
        <div className={`pisa-dash-chart-box ${heightClass}`}>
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
