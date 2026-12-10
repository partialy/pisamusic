import { useState } from "react";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import { Alert, Button, ConfigProvider, Segmented, Skeleton, Tabs, Tag, message } from "antd";
import DiscoverBannerSection from "../components/discoverNative/DiscoverBannerSection";
import DiscoverFaqSection from "../components/discoverNative/DiscoverFaqSection";
import DiscoverModuleOrderPanel from "../components/discoverNative/DiscoverModuleOrderPanel";
import DiscoverNativePreview from "../components/discoverNative/DiscoverNativePreview";
import DiscoverNoticeSection from "../components/discoverNative/DiscoverNoticeSection";
import DiscoverServiceGridSection from "../components/discoverNative/DiscoverServiceGridSection";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { useDiscoverWorkspace } from "../hooks/useDiscoverWorkspace";
import type { DiscoverNativeLayout } from "../types/discoverNative";

function validateNativeBeforeSave(draft: DiscoverNativeLayout): string | null {
  const enabledSet = new Set(draft.modules.filter((m) => m.enabled).map((m) => m.id));
  if (enabledSet.has("service_grid") && draft.serviceEntries.length !== 4) {
    return "开启「服务与常用入口」模块时，必须配置固定 4 个入口";
  }
  if (enabledSet.has("faq_quick") && (draft.faqs.length < 1 || draft.faqs.length > 3)) {
    return "开启「常见问题速览」模块时，需配置 1 至 3 条问答";
  }
  return null;
}

export default function DiscoverConfigPage() {
  const workspace = useDiscoverWorkspace();
  const [sectionTab, setSectionTab] = useState("modules");
  const [mobileView, setMobileView] = useState<"edit" | "preview">("edit");
  const [messageApi, contextHolder] = message.useMessage();

  const ready = workspace.draft !== undefined;
  useAdminConfigSection(ready);

  const handleSave = () => {
    if (!workspace.draft) return;
    const err = validateNativeBeforeSave(workspace.draft);
    if (err) {
      void messageApi.warning(err);
      return;
    }
    void workspace.save();
  };

  const draft = workspace.draft;

  return (
    <div className="pisa-page">
      {contextHolder}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">发现页配置</h2>
            {workspace.dirty && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">
            编排 Pisa Music手机端与 Pisa Music桌面端双端共用的原生发现页积木骨架，支持双端实时预览与热发布。
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {draft && (
            <Segmented
              size="small"
              className="xl:hidden"
              value={mobileView}
              onChange={(v) => setMobileView(v as "edit" | "preview")}
              options={[
                { label: "配置编辑", value: "edit" },
                { label: "实时预览", value: "preview" },
              ]}
            />
          )}
          <Button
            icon={<ReloadOutlined />}
            loading={workspace.loading}
            disabled={workspace.saving}
            onClick={() => void workspace.reload()}
          >
            {workspace.error && !ready ? "重试" : "刷新"}
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={workspace.saving}
            disabled={!ready || !workspace.dirty || workspace.loading}
            onClick={handleSave}
          >
            保存并发布
          </Button>
        </div>
      </header>

      {workspace.error && <Alert type="error" showIcon message={workspace.error} />}

      {draft ? (
        <ConfigProvider componentDisabled={workspace.loading || workspace.saving}>
          <div className="grid grid-cols-1 gap-4 xl:grid-cols-[minmax(0,1fr)_420px]">
            <section className={`pisa-panel min-w-0 ${mobileView === "edit" ? "" : "hidden xl:block"}`}>
              <div className="pisa-panel-body">
                <Tabs
                  activeKey={sectionTab}
                  onChange={setSectionTab}
                  items={[
                    {
                      key: "modules",
                      label: `模块与排序 (${draft.modules.filter((m) => m.enabled).length}/9)`,
                      children: (
                        <DiscoverModuleOrderPanel
                          modules={draft.modules}
                          onChange={(modules) =>
                            workspace.change((prev) => ({ ...prev, modules }))
                          }
                        />
                      ),
                    },
                    {
                      key: "notices",
                      label: `官方公告 (${draft.notices.length}/2)`,
                      children: (
                        <DiscoverNoticeSection
                          notices={draft.notices}
                          onChange={(notices) =>
                            workspace.change((prev) => ({ ...prev, notices }))
                          }
                        />
                      ),
                    },
                    {
                      key: "banner",
                      label: `运营轮播 (${draft.banner.items.length})`,
                      children: (
                        <DiscoverBannerSection
                          banner={draft.banner}
                          onChange={(banner) =>
                            workspace.change((prev) => ({ ...prev, banner }))
                          }
                        />
                      ),
                    },
                    {
                      key: "services",
                      label: `服务入口 (${draft.serviceEntries.length}/4)`,
                      children: (
                        <DiscoverServiceGridSection
                          entries={draft.serviceEntries}
                          onChange={(serviceEntries) =>
                            workspace.change((prev) => ({ ...prev, serviceEntries }))
                          }
                        />
                      ),
                    },
                    {
                      key: "faqs",
                      label: `常见问题 (${draft.faqs.length}/3)`,
                      children: (
                        <DiscoverFaqSection
                          faqs={draft.faqs}
                          faqMoreAction={draft.faqMoreAction}
                          onChangeFaqs={(faqs) =>
                            workspace.change((prev) => ({ ...prev, faqs }))
                          }
                          onChangeMoreAction={(faqMoreAction) =>
                            workspace.change((prev) => ({ ...prev, faqMoreAction }))
                          }
                        />
                      ),
                    },
                  ]}
                />
              </div>
            </section>

            <div className={`min-w-0 ${mobileView === "preview" ? "" : "hidden xl:block"}`}>
              <DiscoverNativePreview layout={draft} />
            </div>
          </div>
        </ConfigProvider>
      ) : (
        !workspace.error && (
          <section className="pisa-panel">
            <div className="pisa-panel-body">
              <Skeleton active />
            </div>
          </section>
        )
      )}
    </div>
  );
}
