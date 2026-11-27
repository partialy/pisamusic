import { Button, Dropdown, Label } from "@heroui/react";
import { AudioLines, FileText, Gauge, House, LayoutGrid, TrendingUp, type LucideIcon } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import { H5_PAGE_MANIFEST } from "../pages/manifest";

const READY_PAGES = H5_PAGE_MANIFEST.filter((page) => page.status === "ready")
  .sort((a, b) => a.sortOrder - b.sortOrder);

const PAGE_ICONS: Partial<Record<string, LucideIcon>> = {
  home: House,
  "quota-rules": FileText,
  quality: AudioLines,
  quota: Gauge,
  boost: TrendingUp,
};

export default function H5PageMenu() {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();

  return (
    <Dropdown>
      <Button
        isIconOnly
        size="sm"
        variant="ghost"
        aria-label="切换页面"
        className="size-11 shrink-0 rounded-full text-foreground"
      >
        <LayoutGrid className="size-5" aria-hidden />
      </Button>
      <Dropdown.Popover placement="bottom end" className="z-50">
        <Dropdown.Menu
          aria-label="已上线业务页面"
          onAction={(key) => {
            const path = String(key);
            if (path !== pathname) navigate({ pathname: path, search });
          }}
        >
          {READY_PAGES.map((page) => {
            const Icon = PAGE_ICONS[page.key] ?? FileText;
            const current = page.path === pathname;
            return (
              <Dropdown.Item
                key={page.key}
                id={page.path}
                textValue={page.title}
                aria-current={current ? "page" : undefined}
                className="min-h-11"
              >
                <Icon className="size-4 shrink-0 text-muted" aria-hidden />
                <Label className={current ? "font-semibold text-accent" : undefined}>{page.title}</Label>
              </Dropdown.Item>
            );
          })}
        </Dropdown.Menu>
      </Dropdown.Popover>
    </Dropdown>
  );
}
