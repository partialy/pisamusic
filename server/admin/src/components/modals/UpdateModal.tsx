import { useEffect, useRef } from "react";
import {
  Alert,
  Button,
  Card,
  DatePicker,
  Descriptions,
  Form,
  Image,
  Input,
  Modal,
  Radio,
  Spin,
  Steps,
  Switch,
  Tag,
  Typography,
} from "antd";
import {
  CheckCircleOutlined,
  CloseCircleOutlined,
  CloudUploadOutlined,
  DeleteOutlined,
  LaptopOutlined,
  MobileOutlined,
  UploadOutlined,
} from "@ant-design/icons";
import dayjs from "dayjs";
import { MODAL_BODY_SCROLL_CLASS } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import UpdatePresentationEditor from "./UpdatePresentationEditor";
import type {
  DesktopUpdateAssetInfo,
  DesktopUpdateAssetType,
  ReleasePlatform,
  UpdateFormDraft,
} from "../../types/config";
import {
  DESKTOP_REQUIRED_SLOTS,
  RELEASE_PLATFORM_LABELS,
  SINGLE_RELEASE_PACKAGE_EXTENSIONS,
  formatReleaseFileSize,
  getMissingDesktopSlotLabels,
  supportsMinimumReleaseVersion,
  type DesktopStagedFiles,
} from "../../utils/releaseFormHelpers";
import { DEFAULT_UPDATE_APP_NAME } from "../../utils/updatePayload";
import type { PendingUpdateIcon, UpdatePreviewItem } from "../../types/config";

const { Text } = Typography;
const { TextArea } = Input;
const DEFAULT_ICON_PREVIEW = "/pisamusic_icon_1024.png";

type Props = {
  draft: UpdateFormDraft;
  currentMinimumVersion: string | null;
  pendingIcon?: PendingUpdateIcon | null;
  previewItems: UpdatePreviewItem[];
  onSelectIcon: (file: File) => void;
  onRestoreDefaultIcon: () => void;
  onSelectPreviews: (files: File[]) => void;
  onRemovePreview: (key: string) => void;
  onMovePreview: (index: number, delta: -1 | 1) => void;
  isNew: boolean;
  isCurrent: boolean;
  step: 0 | 1;
  stagedPackageFile?: File | null;
  stagedDesktopFiles: DesktopStagedFiles;
  existingDesktopAssets: Partial<Record<DesktopUpdateAssetType, DesktopUpdateAssetInfo>>;
  loadingExistingAssets: boolean;
  readingVersion: boolean;
  assetsError?: string;
  onRetryAssets: () => void;
  onBack: () => void;
  onClose: () => void;
  onChange: (next: UpdateFormDraft) => void;
  onPlatformChange: (platform: ReleasePlatform) => void;
  onSelectFiles: (files: File[]) => void;
  onClearPackageFile: () => void;
  onClearDesktopSlot: (slot: DesktopUpdateAssetType) => void;
  onSubmit: () => void;
};

export default function UpdateModal({
  draft,
  currentMinimumVersion,
  pendingIcon,
  previewItems,
  onSelectIcon,
  onRestoreDefaultIcon,
  onSelectPreviews,
  onRemovePreview,
  onMovePreview,
  isNew,
  isCurrent,
  step,
  stagedPackageFile,
  stagedDesktopFiles,
  existingDesktopAssets,
  loadingExistingAssets,
  readingVersion,
  assetsError,
  onRetryAssets,
  onBack,
  onClose,
  onChange,
  onPlatformChange,
  onSelectFiles,
  onClearPackageFile,
  onClearDesktopSlot,
  onSubmit,
}: Props) {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const onSelectPreviewsRef = useRef(onSelectPreviews);
  onSelectPreviewsRef.current = onSelectPreviews;

  useEffect(() => {
    if (step !== 0) return;
    const handlePaste = (event: ClipboardEvent) => {
      const items = Array.from(event.clipboardData?.items ?? [])
        .filter(item => item.kind === "file" && item.type.startsWith("image/"));
      if (!items.length) return;
      const files = items.flatMap((item, index) => {
        const blob = item.getAsFile();
        if (!blob) return [];
        const ext = item.type.split("/")[1]?.replace("jpeg", "jpg") || "png";
        const name = blob.name || `pasted-${Date.now()}-${index + 1}.${ext}`;
        return [blob.name && blob.type ? blob : new File([blob], name, { type: blob.type || item.type })];
      });
      if (!files.length) return;
      event.preventDefault();
      onSelectPreviewsRef.current(files);
    };
    document.addEventListener("paste", handlePaste);
    return () => document.removeEventListener("paste", handlePaste);
  }, [step]);

  const isDesktop = draft.platform === "desktop";
  const supportsMinimum = supportsMinimumReleaseVersion(draft.platform);
  const minimumVersion = draft.minSupportedVersion === undefined ? currentMinimumVersion : draft.minSupportedVersion;
  const minimumMode = draft.minSupportedVersion === undefined ? "inherit" : draft.minSupportedVersion === null ? "none" : "minimum";
  const packageExtensions = draft.platform === "desktop" ? [] : SINGLE_RELEASE_PACKAGE_EXTENSIONS[draft.platform];
  const acceptTypes = isDesktop ? ".exe,.yml,.yaml,.blockmap" : packageExtensions.join(",");
  const missingDesktopSlots = isDesktop
    ? getMissingDesktopSlotLabels(stagedDesktopFiles, existingDesktopAssets)
    : [];
  const parsedTime = draft.updateTime ? dayjs(draft.updateTime) : null;
  const datePickerValue = parsedTime && parsedTime.isValid() ? parsedTime : null;

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={<UploadOutlined className="text-blue-500" />}
          title={isNew ? "发布新版本" : `编辑版本 (${RELEASE_PLATFORM_LABELS[draft.platform]})`}
          extra={
            draft.version ? (
              <Tag color="geekblue" className="font-mono !mr-0">
                {draft.version}
              </Tag>
            ) : null
          }
        />
      }
      width="min(1120px, 94vw)"
      onCancel={onClose}
      footer={[
        <Button key="cancel" onClick={onClose}>取消</Button>,
        ...(step === 1 ? [<Button key="back" onClick={onBack}>上一步</Button>] : []),
        <Button
          key="next"
          type="primary"
          disabled={loadingExistingAssets || readingVersion || Boolean(assetsError)}
          onClick={onSubmit}
        >
          {step === 0 ? "下一步：确认发布" : isNew ? "加入发布队列" : "加入更新队列"}
        </Button>,
      ]}
      destroyOnClose
    >
      <Steps
        size="small"
        current={step}
        items={[{ title: "填写版本与文件" }, { title: "核对并提交" }]}
        className="!mb-4"
      />
      {step === 0 ? (
        <Form layout="vertical" component={false}>
          <div className={MODAL_BODY_SCROLL_CLASS}>
            <div className="grid grid-cols-1 gap-5 lg:grid-cols-12">
              {/* 左栏：基础发布信息、安装包与下载地址 */}
              <div className="space-y-3.5 lg:col-span-7">
                <Form.Item label="发布平台" className="!mb-0">
                  <Radio.Group
                    value={draft.platform}
                    disabled={!isNew}
                    optionType="button"
                    onChange={({ target: { value } }) => {
                      if (value === "android" || value === "desktop" || value === "ios" || value === "mac") onPlatformChange(value);
                    }}
                    className="flex w-full flex-wrap"
                  >
                    <Radio.Button value="android" className="flex-1 text-center">
                      <MobileOutlined className="mr-1.5" />
                      Android
                    </Radio.Button>
                    <Radio.Button value="desktop" className="flex-1 text-center">
                      <LaptopOutlined className="mr-1.5" />
                      Windows
                    </Radio.Button>
                    <Radio.Button value="ios" className="flex-1 text-center">iOS</Radio.Button>
                    <Radio.Button value="mac" className="flex-1 text-center">Mac</Radio.Button>
                  </Radio.Group>
                </Form.Item>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <Form.Item
                    label={
                      <span>
                        版本号
                        <span className="ml-1.5 text-xs font-normal pisa-text-secondary">
                          已自动递增，可手动矫正
                        </span>
                      </span>
                    }
                    required
                    className="!mb-0"
                  >
                    <Input
                      value={draft.version}
                      onChange={(e) => onChange({ ...draft, version: e.target.value })}
                      placeholder={isDesktop ? "例如: v3.6.0" : "例如: v3.6.0"}
                      className="font-mono font-bold"
                    />
                  </Form.Item>

                  <Form.Item label="发布时间" required className="!mb-0">
                    <DatePicker
                      showTime={{ format: "HH:mm" }}
                      format="YYYY-MM-DD HH:mm"
                      allowClear={false}
                      value={datePickerValue}
                      onChange={(val) =>
                        onChange({
                          ...draft,
                          updateTime: val ? val.format("YYYY-MM-DD HH:mm") : "",
                        })
                      }
                      className="w-full font-mono"
                      placeholder="选择发布时间"
                    />
                  </Form.Item>
                </div>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <Form.Item label="平台显示名" className="!mb-0">
                    <Input
                      value={draft.platformLabel}
                      onChange={(e) => onChange({ ...draft, platformLabel: e.target.value })}
                      placeholder="Android / Windows / iOS / Mac"
                    />
                  </Form.Item>

                  <Form.Item label="安装包大小" className="!mb-0">
                    <Input
                      value={draft.fileSizeText}
                      onChange={(e) => onChange({ ...draft, fileSizeText: e.target.value })}
                      placeholder="选择安装包后自动填入，如: 26.7MB"
                    />
                  </Form.Item>
                </div>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  {supportsMinimum ? (
                    <Form.Item label="最低可用版本" className="!mb-0"
                      extra="低于该版本的用户必须更新，已达到该版本的用户可跳过更新。">
                      <Radio.Group
                        value={minimumMode}
                        onChange={(event) => {
                          const value = event.target.value;
                          onChange({ ...draft, minSupportedVersion: value === "inherit" ? undefined : value === "none" ? null : "" });
                        }}
                      >
                        {isNew && (
                          <Radio value="inherit">
                            继承当前门槛{currentMinimumVersion ? `（${currentMinimumVersion}）` : "（当前不限）"}
                          </Radio>
                        )}
                        <Radio value="minimum">指定版本</Radio>
                        <Radio value="none">不限制</Radio>
                      </Radio.Group>
                      {minimumMode === "minimum" && (
                        <div className="mt-2 flex flex-wrap items-center gap-2">
                          <Input
                            aria-label="最低可用版本"
                            className="!w-36"
                            value={draft.minSupportedVersion ?? ""}
                            onChange={(event) => onChange({ ...draft, minSupportedVersion: event.target.value })}
                            maxLength={100}
                            placeholder="例如 3.9.0"
                          />
                          <Button size="small" disabled={!draft.version.trim()}
                            onClick={() => onChange({ ...draft, minSupportedVersion: draft.version.trim() })}>
                            设为发布版本
                          </Button>
                        </div>
                      )}
                    </Form.Item>
                  ) : (
                    <div className="flex items-center justify-between rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5">
                      <div>
                        <Text strong className="text-xs pisa-text-primary">强制更新</Text>
                        <Text type="secondary" className="block text-[11px]">
                          开启后用户必须升级方可使用
                        </Text>
                      </div>
                      <Switch
                        checked={draft.forceUpdate}
                        onChange={(val) => onChange({ ...draft, forceUpdate: val })}
                      />
                    </div>
                  )}

                  <div className="flex items-center justify-between rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5">
                    <div>
                      <Text strong className="text-xs pisa-text-primary">开放下载</Text>
                      <Text type="secondary" className="block text-[11px]">
                        关闭后官网显示“即将开放”
                      </Text>
                    </div>
                    <Switch
                      checked={draft.available}
                      disabled={draft.platform === "android"}
                      onChange={(val) =>
                        onChange({
                          ...draft,
                          available: val || draft.platform === "android",
                        })
                      }
                    />
                  </div>
                </div>

                <Card size="small" className="pisa-panel">
                  <div className="flex flex-col gap-2.5 sm:flex-row sm:items-center sm:justify-between">
                    <div>
                      <Text strong className="text-xs pisa-text-primary">
                        选择发布文件（支持多选，保存后后台上传）
                      </Text>
                      <Text type="secondary" className="mt-0.5 block text-[11px]">
                        {isDesktop
                          ? "请多选或分次补齐：latest.yml、.exe 安装包、.blockmap 差分文件。"
                          : `支持 ${packageExtensions.join("、")}。多选时按该顺序优先匹配。`}
                      </Text>
                    </div>

                    <Button
                      type="primary"
                      size="small"
                      icon={<CloudUploadOutlined />}
                      className="shrink-0"
                      onClick={() => fileInputRef.current?.click()}
                    >
                      选择文件
                    </Button>
                    <input
                      ref={fileInputRef}
                      type="file"
                      multiple
                      accept={acceptTypes}
                      className="hidden"
                      onChange={(e) => {
                        const files = Array.from(e.currentTarget.files ?? []);
                        e.currentTarget.value = "";
                        if (files.length > 0) onSelectFiles(files);
                      }}
                    />
                  </div>

                  {!isDesktop && (
                    <div className="mt-2.5">
                      {stagedPackageFile ? (
                        <div className="flex items-center justify-between rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3 py-1.5 text-xs">
                          <div className="flex min-w-0 items-center gap-2">
                            <Tag color="blue" className="!mr-0">待后台上传</Tag>
                            <span className="truncate font-medium pisa-text-primary">
                              {stagedPackageFile.name}
                            </span>
                            <span className="shrink-0 font-mono pisa-text-secondary">
                              {formatReleaseFileSize(stagedPackageFile.size)}
                            </span>
                          </div>
                          <Button
                            type="link"
                            size="small"
                            danger
                            icon={<DeleteOutlined />}
                            onClick={onClearPackageFile}
                          >
                            移除
                          </Button>
                        </div>
                      ) : draft.releaseFileId ? (
                        <Tag color="success" className="mt-1">
                          已关联安装包资产（不重选将沿用原包）
                        </Tag>
                      ) : (
                        <Text type="secondary" className="text-xs">
                          尚未选择安装包，也可在下方填写下载地址。
                        </Text>
                      )}
                    </div>
                  )}

                  {isDesktop && (
                    <div className="mt-2.5 space-y-2">
                      {assetsError && (
                        <Alert
                          type="error"
                          showIcon
                          message={assetsError}
                          action={<Button size="small" onClick={onRetryAssets}>重试</Button>}
                        />
                      )}
                      {readingVersion && (
                        <div className="flex items-center gap-2 text-xs">
                          <Spin size="small" />
                          正在读取 latest.yml 版本号
                        </div>
                      )}
                      {loadingExistingAssets && (
                        <div className="flex items-center gap-2 text-xs pisa-text-secondary">
                          <Spin size="small" />
                          <span>正在读取该版本已上传的 PC 更新文件...</span>
                        </div>
                      )}

                      <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
                        {DESKTOP_REQUIRED_SLOTS.map((slot) => {
                          const staged = stagedDesktopFiles[slot.type];
                          const existing = existingDesktopAssets[slot.type];
                          const hasExisting = Boolean(existing && existing.status === "uploaded");
                          return (
                            <div
                              key={slot.type}
                              className={`flex flex-col justify-between rounded-lg border p-2 text-xs ${
                                staged
                                  ? "border-blue-500"
                                  : hasExisting
                                  ? "border-emerald-500"
                                  : "border-red-400"
                              }`}
                            >
                              <div>
                                <div className="mb-1 flex items-center justify-between gap-1">
                                  <Text strong className="text-xs pisa-text-primary">{slot.label}</Text>
                                  {staged ? (
                                    <Tag color="blue" className="!mr-0 text-[10px]">待上传</Tag>
                                  ) : hasExisting ? (
                                    <Tag color="success" icon={<CheckCircleOutlined />} className="!mr-0 text-[10px]">
                                      已存在
                                    </Tag>
                                  ) : (
                                    <Tag color="error" icon={<CloseCircleOutlined />} className="!mr-0 text-[10px]">
                                      缺失
                                    </Tag>
                                  )}
                                </div>
                                <p className="mb-0 truncate text-[11px] pisa-text-secondary">
                                  {staged
                                    ? `${staged.name} (${formatReleaseFileSize(staged.size)})`
                                    : hasExisting
                                    ? existing!.fileName
                                    : `尚未匹配 ${slot.label}`}
                                </p>
                              </div>
                              {staged && (
                                <div className="mt-1.5 flex justify-end">
                                  <Button
                                    type="link"
                                    size="small"
                                    danger
                                    onClick={() => onClearDesktopSlot(slot.type)}
                                  >
                                    清除重选
                                  </Button>
                                </div>
                              )}
                            </div>
                          );
                        })}
                      </div>

                      {!loadingExistingAssets && !assetsError && missingDesktopSlots.length > 0 && (
                        <Alert
                          type="warning"
                          showIcon
                          className="text-xs"
                          message={`缺少必选文件：${missingDesktopSlots.join("、")}`}
                        />
                      )}
                    </div>
                  )}
                </Card>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <Form.Item label="直接下载地址" className="!mb-0">
                    <Input
                      value={draft.downloadUrl}
                      onChange={(e) =>
                        onChange({
                          ...draft,
                          downloadUrl: e.target.value,
                          releaseFileId: undefined,
                        })
                      }
                      placeholder={
                        isDesktop
                          ? "上传后自动生成，或手动输入直链"
                          : "选择安装包后自动生成，或手动输入直链"
                      }
                      className="font-mono text-xs"
                    />
                  </Form.Item>

                  <Form.Item label="官网引导地址" required className="!mb-0">
                    <Input
                      value={draft.officialUrl}
                      onChange={(e) => onChange({ ...draft, officialUrl: e.target.value })}
                      className="font-mono text-xs"
                    />
                  </Form.Item>
                </div>

                <Form.Item label="更新日志内容（换行或分号分隔）" required className="!mb-0">
                  <TextArea
                    rows={4}
                    value={draft.updateContent}
                    onChange={(e) => onChange({ ...draft, updateContent: e.target.value })}
                    placeholder="例如: 1. 优化播放流畅度；2. 修复若干已知问题"
                    className="font-mono text-xs"
                  />
                </Form.Item>
              </div>

              {/* 右栏：弹窗展示配置（应用图标、应用名称、新功能截图 OSS 直传） */}
              <div className="lg:col-span-5">
                <UpdatePresentationEditor
                  draft={draft}
                  pendingIcon={pendingIcon}
                  previewItems={previewItems}
                  onChange={onChange}
                  onSelectIcon={onSelectIcon}
                  onRestoreDefaultIcon={onRestoreDefaultIcon}
                  onSelectPreviews={onSelectPreviews}
                  onRemovePreview={onRemovePreview}
                  onMovePreview={onMovePreview}
                />
              </div>
            </div>
          </div>
        </Form>
      ) : (
        <div className={MODAL_BODY_SCROLL_CLASS}>
          <Alert
            showIcon
            type={isNew || isCurrent ? "warning" : "info"}
            message={
              isNew || isCurrent
                ? "发布完成后将影响当前客户端更新配置"
                : "将更新此历史版本"
            }
            description="确认后任务进入全局后台队列，切换页面不会中断。实际上传供应商由对象存储配置决定。"
          />
          <Descriptions
            bordered
            size="small"
            column={2}
            className="mt-3"
            items={[
              { key: "platform", label: "平台", children: draft.platformLabel },
              { key: "version", label: "版本号", children: <Text strong className="font-mono">{draft.version}</Text> },
              { key: "time", label: "发布时间", children: <Text className="font-mono">{draft.updateTime}</Text> },
              supportsMinimum
                ? { key: "mode", label: "最低可用版本", children: minimumVersion
                    ? <Tag color="orange">低于 {minimumVersion} 强制更新</Tag> : <Tag color="success">不限制</Tag> }
                : { key: "mode", label: "更新模式", children: draft.forceUpdate
                    ? <Tag color="error">强制更新</Tag> : <Tag color="success">普通更新</Tag> },
              { key: "available", label: "开放下载", children: draft.available ? "是" : "否" },
              { key: "size", label: "安装包大小", children: draft.fileSizeText || "未填写" },
              {
                key: "presentation",
                label: "弹窗应用信息",
                span: 2,
                children: (
                  <div className="flex items-center gap-3">
                    <Image
                      src={pendingIcon?.previewUrl || draft.appIconUrl.trim() || DEFAULT_ICON_PREVIEW}
                      alt="应用图标"
                      width={36}
                      height={36}
                      className="rounded-lg object-cover"
                    />
                    <span>{draft.appName.trim() || DEFAULT_UPDATE_APP_NAME}</span>
                    {pendingIcon ? (
                      <Tag color="processing" className="!mr-0">待后台压缩上传</Tag>
                    ) : !draft.appIconUrl.trim() ? (
                      <Tag className="!mr-0">默认图标</Tag>
                    ) : null}
                  </div>
                ),
              },
              {
                key: "files",
                label: "发布文件",
                span: 2,
                children: isDesktop ? (
                  <div className="space-y-1">
                    {DESKTOP_REQUIRED_SLOTS.map((slot) => (
                      <div key={slot.type} className="break-all">
                        {slot.label}：{stagedDesktopFiles[slot.type]?.name || existingDesktopAssets[slot.type]?.fileName || "未配置"}
                      </div>
                    ))}
                  </div>
                ) : (
                  stagedPackageFile?.name ||
                  (draft.releaseFileId ? "沿用已关联安装包" : draft.downloadUrl || "未配置")
                ),
              },
              { key: "url", label: "直接下载地址", span: 2, children: <span className="break-all">{draft.downloadUrl || "上传后自动生成"}</span> },
              { key: "official", label: "官网地址", span: 2, children: <span className="break-all">{draft.officialUrl}</span> },
              { key: "content", label: "更新日志", span: 2, children: <span className="whitespace-pre-wrap break-all">{draft.updateContent}</span> },
              {
                key: "previews",
                label: "新功能截图",
                span: 2,
                children: previewItems.length > 0 ? (
                  <Image.PreviewGroup>
                    <div className="flex flex-wrap gap-2">
                      {previewItems.map((item, idx) => (
                        <div key={item.key} className="relative">
                          <Image
                            src={item.kind === "uploaded" ? item.url : item.previewUrl}
                            alt={`截图 ${idx + 1}`}
                            width={72}
                            height={54}
                            className="rounded object-cover"
                          />
                          {item.kind === "pending" && (
                            <span className="pointer-events-none absolute right-0 top-0 rounded-bl bg-blue-600/85 px-1 text-[10px] text-white">
                              待上传
                            </span>
                          )}
                        </div>
                      ))}
                    </div>
                  </Image.PreviewGroup>
                ) : (
                  <Text type="secondary">未配置（客户端自动隐藏截图画廊）</Text>
                ),
              },
            ]}
          />
        </div>
      )}
    </Modal>
  );
}
