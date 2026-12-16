import { useState } from "react";
import { Avatar, Badge, Button, Input, Space, Tag, Upload, message } from "antd";
import type { UploadProps } from "antd";
import { PushpinOutlined, UndoOutlined, UploadOutlined } from "@ant-design/icons";
import { uploadImOfficialAvatar } from "../../api/im";

interface ImOfficialProfileEditorProps {
  inheritedName: string;
  inheritedAvatarUrl: string;
  nicknameOverride: string | null;
  avatarFileId: string | null;
  avatarOverrideUrl: string | null;
  onChangeNickname: (next: string | null) => void;
  onChangeAvatar: (fileId: string | null, previewUrl: string | null) => void;
  onResetAll: () => void;
}

export default function ImOfficialProfileEditor({
  inheritedName,
  inheritedAvatarUrl,
  nicknameOverride,
  avatarFileId,
  avatarOverrideUrl,
  onChangeNickname,
  onChangeAvatar,
  onResetAll,
}: ImOfficialProfileEditorProps) {
  const [uploading, setUploading] = useState(false);

  const effectiveName = nicknameOverride?.trim() || inheritedName || "作者";
  const effectiveAvatarUrl = avatarFileId ? avatarOverrideUrl || "" : inheritedAvatarUrl;
  const fallbackChar = effectiveName.trim().slice(0, 1) || "作";

  const customRequest: UploadProps["customRequest"] = async (options) => {
    const file = options.file as File;
    if (!["image/png", "image/jpeg", "image/webp"].includes(file.type)) {
      message.error("官方头像仅支持 PNG、JPEG 或 WebP 格式");
      options.onError?.(new Error("不支持的格式"));
      return;
    }
    if (file.size > 2 * 1024 * 1024) {
      message.error("官方头像文件大小不能超过 2MB");
      options.onError?.(new Error("文件过大"));
      return;
    }
    setUploading(true);
    try {
      const uploaded = await uploadImOfficialAvatar(file, (pct) => {
        options.onProgress?.({ percent: pct });
      });
      onChangeAvatar(uploaded.fileId, uploaded.avatarUrl);
      message.success("官方头像已上传，点击「保存配置」后生效");
      options.onSuccess?.(uploaded);
    } catch (err) {
      const msg = err instanceof Error ? err.message : "上传官方头像失败";
      message.error(msg);
      options.onError?.(err as Error);
    } finally {
      setUploading(false);
    }
  };

  return (
    <div className="grid grid-cols-1 gap-4 xl:grid-cols-12">
      {/* 左侧覆盖配置 */}
      <section className="pisa-panel xl:col-span-7">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">官方渠道展示资料覆盖</h2>
          <Button
            size="small"
            icon={<UndoOutlined />}
            disabled={!nicknameOverride && !avatarFileId}
            onClick={onResetAll}
          >
            全部恢复继承
          </Button>
        </div>
        <div className="pisa-panel-body space-y-4">
          <div className="space-y-1.5">
            <label htmlFor="im-official-nick" className="text-sm font-medium pisa-text-primary">
              官方昵称覆盖
            </label>
            <div className="flex gap-2">
              <Input
                id="im-official-nick"
                maxLength={32}
                showCount
                allowClear
                value={nicknameOverride ?? ""}
                onChange={(e) => onChangeNickname(e.target.value || null)}
                placeholder={`留空独立继承作者账号昵称（当前继承：${inheritedName || "作者"}）`}
              />
              <Button disabled={!nicknameOverride} onClick={() => onChangeNickname(null)}>
                恢复继承
              </Button>
            </div>
            <p className="text-xs pisa-text-tertiary">
              仅修改普通用户看到的官方渠道名称，不改变真实作者账号身份，也不新建会话或影响未读数。
            </p>
          </div>

          <div className="space-y-2">
            <div className="text-sm font-medium pisa-text-primary">官方头像覆盖</div>
            <div className="flex flex-wrap items-center gap-3">
              <Avatar
                size={48}
                src={effectiveAvatarUrl || undefined}
                className="shrink-0 bg-neutral-900 text-base font-bold text-white dark:bg-neutral-100 dark:text-neutral-900"
              >
                {fallbackChar}
              </Avatar>
              <Space wrap>
                <Upload
                  accept="image/png,image/jpeg,image/webp"
                  showUploadList={false}
                  customRequest={customRequest}
                  disabled={uploading}
                >
                  <Button icon={<UploadOutlined />} loading={uploading}>
                    上传官方头像
                  </Button>
                </Upload>
                <Button
                  disabled={!avatarFileId}
                  onClick={() => onChangeAvatar(null, null)}
                >
                  恢复继承
                </Button>
              </Space>
            </div>
            <p className="text-xs pisa-text-tertiary">
              支持 PNG / JPEG / WebP（≤ 2MB、长宽 ≤ 1024px），通过受管对象存储直传；留空独立继承作者头像或系统默认官方头像。
            </p>
          </div>
        </div>
      </section>

      {/* 右侧普通用户端 3 处实时预览 */}
      <section className="pisa-panel xl:col-span-5">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">普通用户端实时预览</h2>
          <Tag>有效资料</Tag>
        </div>
        <div className="pisa-panel-body space-y-3">
          {/* 1. 消息列表官方置顶行 */}
          <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
            <div className="mb-2 flex items-center justify-between text-[11px] pisa-text-tertiary">
              <span>1. 消息列表 · 官方置顶行</span>
              <span>48dp 圆头像</span>
            </div>
            <div className="flex items-center gap-3 rounded-lg border border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)] px-3 py-2.5">
              <div className="relative shrink-0">
                <Avatar
                  size={44}
                  src={effectiveAvatarUrl || undefined}
                  className="bg-neutral-900 font-bold text-white dark:bg-neutral-100 dark:text-neutral-900"
                >
                  {fallbackChar}
                </Avatar>
                <span className="absolute bottom-0 right-0 h-2.5 w-2.5 rounded-full border-2 border-[var(--pisa-page-surface)] bg-emerald-500" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <span className="truncate text-sm font-bold pisa-text-primary">{effectiveName}</span>
                  <Tag className="!m-0 !px-1 !text-[10px] !leading-[16px]">
                    官方
                  </Tag>
                  <PushpinOutlined className="shrink-0 text-[11px] pisa-text-secondary" />
                </div>
                <div className="mt-0.5 truncate text-xs pisa-text-secondary">
                  你好，刚才反馈的问题已经修复了。
                </div>
              </div>
              <div className="flex shrink-0 flex-col items-end gap-1">
                <span className="text-[11px] tabular-nums pisa-text-tertiary">22:32</span>
                <Badge count={3} size="small" />
              </div>
            </div>
          </div>

          {/* 2. 聊天顶栏预览（无头像右下角重复绿点，恒显在线） */}
          <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
            <div className="mb-2 flex items-center justify-between text-[11px] pisa-text-tertiary">
              <span>2. 聊天顶栏 · 头像无重复绿点</span>
              <span>用户侧恒在线</span>
            </div>
            <div className="flex items-center gap-2.5 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] px-3 py-2">
              <Avatar
                size={36}
                src={effectiveAvatarUrl || undefined}
                className="shrink-0 bg-neutral-900 font-bold text-white dark:bg-neutral-100 dark:text-neutral-900"
              >
                {fallbackChar}
              </Avatar>
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <span className="truncate text-[13.5px] font-bold pisa-text-primary">{effectiveName}</span>
                  <Tag className="!m-0 !px-1 !text-[10px] !leading-[16px]">
                    官方
                  </Tag>
                </div>
                <div className="mt-0.5 flex items-center gap-1 text-[11px] font-medium text-emerald-600 dark:text-emerald-400">
                  <span className="inline-block h-1.5 w-1.5 rounded-full bg-emerald-500" />
                  <span>在线</span>
                </div>
              </div>
            </div>
          </div>

          {/* 3. 专用 IM 磨砂横幅预览 */}
          <div className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-3">
            <div className="mb-2 flex items-center justify-between text-[11px] pisa-text-tertiary">
              <span>3. 顶部专用 IM 磨砂横幅</span>
              <span>44dp 圆头像</span>
            </div>
            <div className="flex items-center gap-2.5 rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] px-3 py-2.5 shadow-sm">
              <Avatar
                size={40}
                src={effectiveAvatarUrl || undefined}
                className="shrink-0 bg-neutral-900 font-bold text-white dark:bg-neutral-100 dark:text-neutral-900"
              >
                {fallbackChar}
              </Avatar>
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <span className="truncate text-[13px] font-bold pisa-text-primary">{effectiveName}</span>
                  <Tag className="!m-0 !px-1 !text-[10px] !leading-[16px]">
                    官方
                  </Tag>
                </div>
                <div className="mt-0.5 truncate text-xs pisa-text-secondary">
                  你好，刚才的问题已经修复了，升级后可以试一下。
                </div>
              </div>
              <div className="flex shrink-0 flex-col items-end gap-1">
                <span className="text-[10.5px] pisa-text-tertiary">刚刚</span>
                <Badge count={2} size="small" />
              </div>
            </div>
          </div>

          <div className="text-[11.5px] pisa-text-tertiary">
            <div>
              当前昵称来源：
              <b className="pisa-text-secondary">
                {nicknameOverride?.trim() ? "官方昵称覆盖" : `继承作者账号「${inheritedName || "作者"}」`}
              </b>
            </div>
            <div>
              当前头像来源：
              <b className="pisa-text-secondary">
                {avatarFileId ? "官方受管头像覆盖" : "继承作者账号头像 / 默认官方头像"}
              </b>
            </div>
          </div>
        </div>
      </section>
    </div>
  );
}
