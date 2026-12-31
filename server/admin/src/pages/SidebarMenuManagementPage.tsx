import { describeAction, definition, parseAction } from "../shared/pmAction/protocol";
import { useEffect, useState, type ReactNode } from "react";
import { useLocation, useNavigate, useSearchParams } from "react-router-dom";
import {
  Button,
  Empty,
  Input,
  Popconfirm,
  Radio,
  Segmented,
  Space,
  Switch,
  Tabs,
  Tag,
  Typography,
} from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  RedoOutlined,
} from "@ant-design/icons";
import { fetchSidebarMenu, saveSidebarMenu } from "../api/sidebarMenu";
import BuiltinItemEditModal from "../components/sidebarMenu/BuiltinItemEditModal";
import SidebarMenuItemModal from "../components/sidebarMenu/SidebarMenuItemModal";
import SidebarMenuPreview from "../components/sidebarMenu/SidebarMenuPreview";
import SystemSettingsPage from "../components/system/SystemSettingsPage";
import { useSystemSettingsEditor, type SystemSettingsEditor } from "../hooks/useSystemSettingsEditor";
import {
  DEFAULT_SIDEBAR_BADGE_RULE,
  SIDEBAR_BUILTIN_META,
  describeSidebarBadgeRule,
  type SidebarBuiltinItem,
  type SidebarListSection,
  type SidebarMenuConfig,
  type SidebarMenuItem,
  type SidebarSectionKind,
} from "../types/sidebarMenu";

function createDefaultBuiltinItems(): SidebarBuiltinItem[] {
  return SIDEBAR_BUILTIN_META.map((m) => ({
    key: m.key,
    enabled: m.key !== "kl_auto" && m.key !== "contact_author",
    name: "",
    iconType: "default",
    iconFileId: null,
    iconValue: "",
    iconColor: "",
    iconUrl: "",
  }));
}

type MenuTab = "list" | "grid" | "builtin";

function createSectionId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `sec_${crypto.randomUUID().replace(/-/g, "").slice(0, 12)}`;
  }
  return `sec_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 6)}`;
}

/** 旧数据可能缺失 badgeRule，加载/保存后统一兜底归一，保证列表与预览判定一致。 */
function normalizeItemBadgeRule(item: SidebarMenuItem): SidebarMenuItem {
  return {
    ...item,
    badgeRule: item.badgeRule
      ? { ...DEFAULT_SIDEBAR_BADGE_RULE, ...item.badgeRule }
      : { ...DEFAULT_SIDEBAR_BADGE_RULE },
  };
}

function normalizeConfig(config: SidebarMenuConfig): SidebarMenuConfig {
  return {
    builtinItems: config.builtinItems?.length ? config.builtinItems : createDefaultBuiltinItems(),
    listSections: (config.listSections ?? []).map((sec) => ({
      ...sec,
      items: (sec.items ?? []).map(normalizeItemBadgeRule),
    })),
    gridSection: {
      enabled: config.gridSection?.enabled ?? false,
      position: config.gridSection?.position ?? "top",
      columns: 4,
      items: (config.gridSection?.items ?? []).map(normalizeItemBadgeRule),
    },
    updatedAt: config.updatedAt ?? 0,
  };
}

async function loadConfig(): Promise<SidebarMenuConfig> {
  return normalizeConfig(await fetchSidebarMenu());
}

async function persistConfig(config: SidebarMenuConfig): Promise<SidebarMenuConfig> {
  const saved = await saveSidebarMenu({
    builtinItems: config.builtinItems,
    listSections: config.listSections.map((section, index) => ({
      ...section,
      sortOrder: index,
      items: section.items.map((item, sortOrder) => ({ ...item, sortOrder })),
    })),
    gridSection: {
      ...config.gridSection,
      items: config.gridSection.items.map((item, sortOrder) => ({ ...item, sortOrder })),
    },
  });
  return normalizeConfig(saved);
}

function badgeLabel(item: SidebarMenuItem) {
  let base: ReactNode;
  if (item.badgeType === "text") base = <Tag color="blue">文字: {item.subtitleText}</Tag>;
  else if (item.badgeType === "dot_once")
    base = <Tag color="red">一次性红点 v{item.badgeVersion}</Tag>;
  else if (item.badgeType === "dot_always") base = <Tag color="volcano">常驻红点</Tag>;
  else base = <Tag>无角标</Tag>;

  const rule = item.badgeRule ?? DEFAULT_SIDEBAR_BADGE_RULE;
  if (rule.mode === "off") return base;
  return (
    <>
      {base}
      <Tag color="magenta">定时规则: {describeSidebarBadgeRule(rule)}</Tag>
    </>
  );
}

function openTypeLabel(item: SidebarMenuItem) {
  const action = parseAction(item.action.default);
  return <Tag>{definition(action.operation).label}</Tag>;
}

function builtinIconLabel(item: SidebarBuiltinItem) {
  if (item.iconType === "default") return <Tag>默认图标</Tag>;
  if (item.iconType === "none") return <Tag>无图标</Tag>;
  if (item.iconType === "image") return <Tag color="geekblue">自定义图片</Tag>;
  if (item.iconType === "svg") return <Tag color="purple">自定义 SVG</Tag>;
  return <Tag color="cyan">预置: {item.iconValue}</Tag>;
}

export default function SidebarMenuManagementPage() {
  const editor = useSystemSettingsEditor("sidebarMenus", "侧栏菜单配置", loadConfig, persistConfig);
  return (
    <SystemSettingsPage
      title="侧栏菜单"
      description="配置客户端的横栏、宫格及内置入口。保存并发布后生效。"
      editor={editor}
      saveLabel="保存并发布"
    >
      {(config) => <SidebarMenuEditor config={config} setConfig={editor.change} />}
    </SystemSettingsPage>
  );
}

function SidebarMenuEditor({ config, setConfig }: {
  config: SidebarMenuConfig;
  setConfig: SystemSettingsEditor<SidebarMenuConfig>["change"];
}) {
  const navigate = useNavigate();
  const [activeTab, setActiveTab] = useState<MenuTab>("list");
  const [view, setView] = useState<"edit" | "preview">("edit");
  const [params] = useSearchParams();
  const { key } = useLocation();
  const section = params.get("section");

  useEffect(() => {
    if (section === "list" || section === "grid" || section === "builtin") {
      setActiveTab(section);
      setView("edit");
    }
  }, [key, section]);

  const [modalOpen, setModalOpen] = useState(false);
  const [modalSection, setModalSection] = useState<SidebarSectionKind>("list");
  const [targetListSectionId, setTargetListSectionId] = useState<string | null>(null);
  const [editingItem, setEditingItem] = useState<SidebarMenuItem | null>(null);

  const [builtinModalOpen, setBuiltinModalOpen] = useState(false);
  const [editingBuiltin, setEditingBuiltin] = useState<SidebarBuiltinItem | null>(null);

  const updateListSections = (updater: (prev: SidebarListSection[]) => SidebarListSection[]) => {
    setConfig((prev) => ({
      ...prev,
      listSections: updater(prev.listSections).map((sec, idx) => ({
        ...sec,
        sortOrder: idx,
        items: sec.items.map((item, itemIdx) => ({ ...item, sortOrder: itemIdx })),
      })),
    }));
  };

  const updateListSectionItems = (
    sectionId: string,
    updater: (prev: SidebarMenuItem[]) => SidebarMenuItem[],
  ) => {
    updateListSections((sections) =>
      sections.map((sec) => (sec.id === sectionId ? { ...sec, items: updater(sec.items) } : sec)),
    );
  };

  const updateGridItems = (updater: (prev: SidebarMenuItem[]) => SidebarMenuItem[]) => {
    setConfig((prev) => ({
      ...prev,
      gridSection: {
        ...prev.gridSection,
        items: updater(prev.gridSection.items).map((item, idx) => ({
          ...item,
          sortOrder: idx,
        })),
      },
    }));
  };

  const moveListSection = (index: number, delta: -1 | 1) => {
    updateListSections((sections) => {
      const target = index + delta;
      if (target < 0 || target >= sections.length) return sections;
      const copy = [...sections];
      const [moved] = copy.splice(index, 1);
      copy.splice(target, 0, moved!);
      return copy;
    });
  };

  const moveItemInList = (
    items: SidebarMenuItem[],
    index: number,
    delta: -1 | 1,
  ): SidebarMenuItem[] => {
    const target = index + delta;
    if (target < 0 || target >= items.length) return items;
    const copy = [...items];
    const [moved] = copy.splice(index, 1);
    copy.splice(target, 0, moved!);
    return copy;
  };

  const renderItemList = (
    section: SidebarSectionKind,
    items: SidebarMenuItem[],
    listSectionId: string | null,
  ) => {
    if (!items.length) {
      return <Empty description="暂无菜单项，点击右上方新增" image={Empty.PRESENTED_IMAGE_SIMPLE} />;
    }
    const applyItemsUpdate = (updater: (prev: SidebarMenuItem[]) => SidebarMenuItem[]) => {
      if (section === "grid") {
        updateGridItems(updater);
      } else if (listSectionId) {
        updateListSectionItems(listSectionId, updater);
      }
    };

    return (
      <div className="space-y-2">
        {items.map((item, index) => (
          <div
            key={item.id}
            className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--pisa-page-line)] py-2.5 last:border-b-0"
          >
            <div className="min-w-0 flex-1 space-y-1">
              <div className="flex flex-wrap items-center gap-1.5">
                <Typography.Text strong className="truncate max-w-[180px]">
                  {item.name}
                </Typography.Text>
                {!item.enabled && <Tag>已停用</Tag>}
                {openTypeLabel(item)}
                {badgeLabel(item)}
              </div>
              <div className="truncate text-xs pisa-text-secondary">
                {describeAction(parseAction(item.action.default))}
              </div>
            </div>

            <Space size={4} wrap>
              <Switch
                size="small"
                aria-label={`启用${item.name}`}
                checked={item.enabled}
                onChange={(checked) =>
                  applyItemsUpdate((prev) =>
                    prev.map((p) => (p.id === item.id ? { ...p, enabled: checked } : p)),
                  )
                }
              />
              {item.badgeType === "dot_once" && (
                <Button
                  size="small"
                  icon={<RedoOutlined />}
                  title="递增红点版本，使客户端重新展示一次红点"
                  onClick={() =>
                    applyItemsUpdate((prev) =>
                      prev.map((p) =>
                        p.id === item.id ? { ...p, badgeVersion: p.badgeVersion + 1 } : p,
                      ),
                    )
                  }
                >
                  重置红点
                </Button>
              )}
              <Button
                size="small"
                aria-label={`上移${item.name}`}
                icon={<ArrowUpOutlined />}
                disabled={index === 0}
                onClick={() => applyItemsUpdate((prev) => moveItemInList(prev, index, -1))}
              />
              <Button
                size="small"
                aria-label={`下移${item.name}`}
                icon={<ArrowDownOutlined />}
                disabled={index === items.length - 1}
                onClick={() => applyItemsUpdate((prev) => moveItemInList(prev, index, 1))}
              />
              <Button
                size="small"
                aria-label={`编辑${item.name}`}
                icon={<EditOutlined />}
                onClick={() => {
                  setModalSection(section);
                  setTargetListSectionId(listSectionId);
                  setEditingItem(item);
                  setModalOpen(true);
                }}
              />
              <Popconfirm
                title="确认删除该菜单项？"
                onConfirm={() =>
                  applyItemsUpdate((prev) => prev.filter((p) => p.id !== item.id))
                }
              >
                <Button size="small" danger aria-label={`删除${item.name}`} icon={<DeleteOutlined />} />
              </Popconfirm>
            </Space>
          </div>
        ))}
      </div>
    );
  };

  const totalListItemsCount = config.listSections.reduce((sum, s) => sum + s.items.length, 0);

  return (
    <>
      <div className="xl:hidden">
        <Segmented<"edit" | "preview">
          aria-label="侧栏菜单视图"
          value={view}
          onChange={setView}
          options={[
            { label: "菜单配置", value: "edit" },
            { label: "实时预览", value: "preview" },
          ]}
        />
      </div>
      <div className="grid min-w-0 items-start gap-4 xl:grid-cols-[minmax(0,15fr)_minmax(0,9fr)]">
        <section className={`pisa-panel ${view === "edit" ? "" : "hidden xl:flex"}`}>
          <div className="pisa-panel-body">
              <Tabs
                activeKey={activeTab}
                onChange={(value) => {
                  if (value === "list" || value === "grid" || value === "builtin") setActiveTab(value);
                }}
                items={[
                  {
                    key: "list",
                    label: `横栏区块 (${config.listSections.length} 块 / ${totalListItemsCount} 项)`,
                    children: (
                      <div className="space-y-4">
                        <div className="flex flex-wrap items-center justify-between gap-3">
                          <span className="text-xs pisa-text-secondary">
                            区块可分别命名和排序。标题留空时显示分割线。
                          </span>
                          <Button
                            icon={<PlusOutlined />}
                            onClick={() => {
                              updateListSections((prev) => [
                                ...prev,
                                {
                                  id: createSectionId(),
                                  enabled: true,
                                  sortOrder: prev.length,
                                  title: "",
                                  items: [],
                                },
                              ]);
                            }}
                          >
                            新增横栏区块
                          </Button>
                        </div>

                        {!config.listSections.length ? (
                          <Empty description="暂无横栏区块，点击右上方新增区块" image={Empty.PRESENTED_IMAGE_SIMPLE} />
                        ) : (
                          <div className="space-y-4">
                            {config.listSections.map((sec, secIndex) => (
                              <div
                                key={sec.id}
                                className="space-y-3 rounded-md border border-[var(--pisa-page-line)] p-3"
                              >
                                <div className="flex flex-wrap items-center justify-between gap-2">
                                  <Space wrap className="min-w-0 flex-1">
                                    <Tag color="blue">区块 #{secIndex + 1}</Tag>
                                    <Switch
                                      size="small"
                                      aria-label={`启用区块 ${secIndex + 1}`}
                                      checked={sec.enabled}
                                      checkedChildren="启用"
                                      unCheckedChildren="停用"
                                      onChange={(checked) =>
                                        updateListSections((prev) =>
                                          prev.map((s) =>
                                            s.id === sec.id ? { ...s, enabled: checked } : s,
                                          ),
                                        )
                                      }
                                    />
                                    <Input
                                      size="small"
                                      style={{ width: 180, maxWidth: "100%" }}
                                      aria-label={`区块 ${secIndex + 1} 标题`}
                                      maxLength={20}
                                      placeholder="区块标题（留空显示分割线）"
                                      value={sec.title}
                                      onChange={(e) =>
                                        updateListSections((prev) =>
                                          prev.map((s) =>
                                            s.id === sec.id ? { ...s, title: e.target.value } : s,
                                          ),
                                        )
                                      }
                                    />
                                  </Space>

                                  <Space size={4} wrap>
                                    <Button
                                      size="small"
                                      aria-label={`上移区块 ${secIndex + 1}`}
                                      icon={<ArrowUpOutlined />}
                                      disabled={secIndex === 0}
                                      onClick={() => moveListSection(secIndex, -1)}
                                    />
                                    <Button
                                      size="small"
                                      aria-label={`下移区块 ${secIndex + 1}`}
                                      icon={<ArrowDownOutlined />}
                                      disabled={secIndex === config.listSections.length - 1}
                                      onClick={() => moveListSection(secIndex, 1)}
                                    />
                                    <Button
                                      size="small"
                                      icon={<PlusOutlined />}
                                      onClick={() => {
                                        setModalSection("list");
                                        setTargetListSectionId(sec.id);
                                        setEditingItem(null);
                                        setModalOpen(true);
                                      }}
                                    >
                                      新增入口
                                    </Button>
                                    <Popconfirm
                                      title="确认删除整个区块及其入口？"
                                      onConfirm={() =>
                                        updateListSections((prev) =>
                                          prev.filter((s) => s.id !== sec.id),
                                        )
                                      }
                                    >
                                      <Button size="small" danger aria-label={`删除区块 ${secIndex + 1}`} icon={<DeleteOutlined />} />
                                    </Popconfirm>
                                  </Space>
                                </div>

                                {renderItemList("list", sec.items, sec.id)}
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                    ),
                  },
                  {
                    key: "grid",
                    label: `宫格入口 (${config.gridSection.items.length})`,
                    children: (
                      <div className="space-y-4">
                        <div className="flex flex-wrap items-center justify-between gap-3">
                          <Space wrap>
                            <span className="text-sm font-medium">启用宫格</span>
                            <Switch
                              aria-label="启用宫格"
                              checked={config.gridSection.enabled}
                              onChange={(checked) => {
                                setConfig((prev) => ({
                                  ...prev,
                                  gridSection: { ...prev.gridSection, enabled: checked },
                                }));
                              }}
                            />
                            <span className="ml-2 text-sm font-medium">每行 4 列</span>
                            <span className="ml-2 text-sm font-medium">手机侧栏位置</span>
                            <Radio.Group
                              optionType="button"
                              value={config.gridSection.position}
                              onChange={(e) => {
                                setConfig((prev) => ({
                                  ...prev,
                                  gridSection: {
                                    ...prev.gridSection,
                                    position: e.target.value,
                                  },
                                }));
                              }}
                            >
                              <Radio.Button value="top">顶部（内置列表上方）</Radio.Button>
                              <Radio.Button value="bottom">底部（列表最下方）</Radio.Button>
                            </Radio.Group>
                          </Space>
                          <Button
                            icon={<PlusOutlined />}
                            onClick={() => {
                              setModalSection("grid");
                              setTargetListSectionId(null);
                              setEditingItem(null);
                              setModalOpen(true);
                            }}
                          >
                            新增宫格入口
                          </Button>
                        </div>

                        {renderItemList("grid", config.gridSection.items, null)}
                      </div>
                    ),
                  },
                  {
                    key: "builtin",
                    label: "内置入口控制 (4)",
                    children: (
                      <div className="space-y-3">
                        <div className="text-xs pisa-text-secondary">
                          内置入口按固定顺序显示。客户端离线或处于本地模式时默认全部显示。
                        </div>
                        <div className="space-y-2">
                          {config.builtinItems.map((item) => {
                            const meta = SIDEBAR_BUILTIN_META.find((m) => m.key === item.key);
                            const displayName = item.name.trim() || meta?.defaultName || item.key;
                            const permissionControlled =
                              item.key === "firefly" || item.key === "kl_auto" || item.key === "contact_author";
                            return (
                              <div
                                key={item.key}
                                className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--pisa-page-line)] py-2.5 last:border-b-0"
                              >
                                <div className="min-w-0 flex-1 space-y-1">
                                  <div className="flex flex-wrap items-center gap-1.5">
                                    <Typography.Text strong>{displayName}</Typography.Text>
                                    {item.name.trim() && (
                                      <Tag color="blue">已改名（原：{meta?.defaultName}）</Tag>
                                    )}
                                    {!permissionControlled && !item.enabled && <Tag color="default">已隐藏</Tag>}
                                    {builtinIconLabel(item)}
                                  </div>
                                  <div className="text-xs pisa-text-secondary">{meta?.description}</div>
                                </div>
                                <Space size={4} wrap>
                                  {permissionControlled ? (
                                    <Button
                                      size="small"
                                      type="link"
                                      onClick={() => navigate("/permissions?tab=defaults")}
                                    >
                                      在权限配置控制显隐
                                    </Button>
                                  ) : (
                                    <Switch
                                      size="small"
                                      aria-label={`显示${displayName}`}
                                      checked={item.enabled}
                                      checkedChildren="显示"
                                      unCheckedChildren="隐藏"
                                      onChange={(checked) => {
                                        setConfig((prev) => ({
                                          ...prev,
                                          builtinItems: prev.builtinItems.map((b) =>
                                            b.key === item.key ? { ...b, enabled: checked } : b,
                                          ),
                                        }));
                                      }}
                                    />
                                  )}
                                  <Button
                                    size="small"
                                    icon={<EditOutlined />}
                                    onClick={() => {
                                      setEditingBuiltin(item);
                                      setBuiltinModalOpen(true);
                                    }}
                                  >
                                    名称与图标
                                  </Button>
                                </Space>
                              </div>
                            );
                          })}
                        </div>
                      </div>
                    ),
                  },
                ]}
              />
          </div>
        </section>
        <div className={`min-w-0 ${view === "preview" ? "" : "hidden xl:block"}`}>
          <SidebarMenuPreview config={config} />
        </div>
      </div>

      <SidebarMenuItemModal
        open={modalOpen}
        section={modalSection}
        initialItem={editingItem}
        onCancel={() => setModalOpen(false)}
        onSubmit={(submitted) => {
          const apply = (prev: SidebarMenuItem[]) => {
            const exists = prev.some((i) => i.id === submitted.id);
            if (exists) {
              return prev.map((i) => (i.id === submitted.id ? submitted : i));
            }
            return [...prev, { ...submitted, sortOrder: prev.length }];
          };
          if (modalSection === "grid") {
            updateGridItems(apply);
          } else if (targetListSectionId) {
            updateListSectionItems(targetListSectionId, apply);
          }
          setModalOpen(false);
        }}
      />

      <BuiltinItemEditModal
        open={builtinModalOpen}
        item={editingBuiltin}
        onCancel={() => setBuiltinModalOpen(false)}
        onSubmit={(updated) => {
          setConfig((prev) => ({
            ...prev,
            builtinItems: prev.builtinItems.map((b) => (b.key === updated.key ? updated : b)),
          }));
          setBuiltinModalOpen(false);
        }}
      />
    </>
  );
}
