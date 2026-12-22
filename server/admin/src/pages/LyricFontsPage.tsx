import { useCallback, useEffect, useRef, useState } from "react";
import {
  Alert,
  Button,
  Checkbox,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Progress,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  Upload,
  message,
} from "antd";
import { EyeOutlined, PlusOutlined, ReloadOutlined, UploadOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import {
  MAX_LYRIC_FONT_BYTES,
  deleteLyricFont,
  fetchAdminFontBuffer,
  listLyricFonts,
  publishLyricFont,
  saveLyricFont,
  uploadLyricFontFile,
  type LyricFontRow,
  type LyricFontSaveRequest,
  type LyricFontVariant,
} from "../api/lyricFonts";
import { MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";

const DEFAULT_PREVIEW_TEXT = "微风轻轻吹过，听见你的声音";

function errorText(e: unknown) {
  return e instanceof Error ? e.message : "操作失败";
}

function formatSize(bytes: number) {
  if (!bytes || bytes <= 0) return "0 B";
  if (bytes >= 1024 * 1024) return (bytes / (1024 * 1024)).toFixed(2) + " MB";
  return (bytes / 1024).toFixed(1) + " KB";
}

function validateSelectedFontFile(file: File): string | null {
  const lower = file.name.toLowerCase();
  if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) {
    return "仅支持 .ttf 或 .otf 字体文件";
  }
  if (file.size <= 0 || file.size > MAX_LYRIC_FONT_BYTES) {
    return "字体文件大小不能超过 25 MiB";
  }
  return null;
}

async function registerFontFace(family: string, buffer: ArrayBuffer, weight: "400" | "700") {
  const face = new FontFace(family, buffer, { weight });
  await face.load();
  document.fonts.add(face);
}

export default function LyricFontsPage() {
  const [rows, setRows] = useState<LyricFontRow[]>([]);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(20);
  const [total, setTotal] = useState(0);
  const [keyword, setKeyword] = useState("");
  const [enabledFilter, setEnabledFilter] = useState<"all" | "true" | "false">("all");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  // 表格内已加载预览的字体 family 映射
  const [loadedFamilies, setLoadedFamilies] = useState<Record<string, string>>({});
  const [loadingPreviewId, setLoadingPreviewId] = useState<string | null>(null);
  const loadedKeysRef = useRef<Set<string>>(new Set());

  // 预览弹窗
  const [previewTarget, setPreviewTarget] = useState<LyricFontRow | null>(null);
  const [previewInput, setPreviewInput] = useState(DEFAULT_PREVIEW_TEXT);

  // 新增/编辑弹窗
  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<LyricFontRow | null>(null);
  const [regularFile, setRegularFile] = useState<File>();
  const [boldFile, setBoldFile] = useState<File>();
  const [clearBold, setClearBold] = useState(false);
  const [localPreviewFamily, setLocalPreviewFamily] = useState<string | null>(null);
  const [localPreviewBoldReady, setLocalPreviewBoldReady] = useState(false);
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);
  const uploads = useRef<Partial<Record<LyricFontVariant, { file: File; sessionId: string }>>>({});
  const [pendingSave, setPendingSave] = useState<LyricFontSaveRequest>();
  const [confirming, setConfirming] = useState(false);
  const [regularProgress, setRegularProgress] = useState(0);
  const [boldProgress, setBoldProgress] = useState(0);
  const [editorError, setEditorError] = useState("");
  const [form] = Form.useForm();
  const previewTextWatch = Form.useWatch("previewText", form);

  const reload = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const result = await listLyricFonts(
        offset,
        limit,
        keyword,
        enabledFilter === "all" ? undefined : enabledFilter
      );
      setRows(result.list);
      setTotal(result.total);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }, [offset, limit, keyword, enabledFilter]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const ensureRowFontLoaded = useCallback(async (row: LyricFontRow) => {
    const key = `${row.id}:${row.regular_sha256}:${row.bold_sha256}`;
    if (loadedKeysRef.current.has(key)) {
      return loadedFamilies[row.id] ?? `pm-lyric-font-${row.id}-${row.regular_sha256.slice(0, 8)}`;
    }
    if (!row.regularPreviewUrl) return null;
    setLoadingPreviewId(row.id);
    try {
      const family = `pm-lyric-font-${row.id}-${row.regular_sha256.slice(0, 8)}`;
      const regBuf = await fetchAdminFontBuffer(row.regularPreviewUrl);
      await registerFontFace(family, regBuf, "400");
      if (row.boldPreviewUrl) {
        const boldBuf = await fetchAdminFontBuffer(row.boldPreviewUrl);
        await registerFontFace(family, boldBuf, "700");
      }
      loadedKeysRef.current.add(key);
      setLoadedFamilies((prev) => ({ ...prev, [row.id]: family }));
      return family;
    } catch (e) {
      message.error(`加载「${row.name}」预览失败：${errorText(e)}`);
      return null;
    } finally {
      setLoadingPreviewId((curr) => (curr === row.id ? null : curr));
    }
  }, [loadedFamilies]);

  function openCreate() {
    if (pendingSave) { setEditorOpen(true); return; }
    uploads.current = {};
    setEditing(null);
    setRegularFile(undefined);
    setBoldFile(undefined);
    setClearBold(false);
    setLocalPreviewFamily(null);
    setLocalPreviewBoldReady(false);
    setRegularProgress(0);
    setBoldProgress(0);
    setEditorError("");
    form.setFieldsValue({
      id: "",
      name: "",
      author: "",
      license: "SIL OFL 1.1",
      description: "",
      previewText: DEFAULT_PREVIEW_TEXT,
      sortOrder: 0,
      enabled: true,
    });
    setEditorOpen(true);
  }

  function openEdit(row: LyricFontRow) {
    if (pendingSave) { setEditorOpen(true); return; }
    uploads.current = {};
    setEditing(row);
    setRegularFile(undefined);
    setBoldFile(undefined);
    setClearBold(false);
    setLocalPreviewFamily(loadedFamilies[row.id] ?? null);
    setLocalPreviewBoldReady(Boolean(row.bold_file_id));
    setRegularProgress(0);
    setBoldProgress(0);
    setEditorError("");
    form.setFieldsValue({
      id: row.id,
      name: row.name,
      author: row.author,
      license: row.license,
      description: row.description,
      previewText: row.preview_text || DEFAULT_PREVIEW_TEXT,
      sortOrder: Number(row.sort_order),
      enabled: Boolean(row.enabled),
    });
    setEditorOpen(true);
  }

  async function handleSelectLocalFile(file: File, variant: "regular" | "bold") {
    if (savingRef.current || pendingSave) return false;
    const invalid = validateSelectedFontFile(file);
    if (invalid) {
      message.error(invalid);
      return false;
    }
    if (variant === "regular") {
      setRegularFile(file);
      setRegularProgress(0);
    } else {
      setBoldFile(file);
      setClearBold(false);
      setBoldProgress(0);
    }
    try {
      const family = localPreviewFamily?.startsWith("pm-local-preview-")
        ? localPreviewFamily
        : `pm-local-preview-${Date.now()}`;
      const buf = await file.arrayBuffer();
      await registerFontFace(family, buf, variant === "bold" ? "700" : "400");
      setLocalPreviewFamily(family);
      if (variant === "bold") setLocalPreviewBoldReady(true);
    } catch {
      message.warning("浏览器暂时无法解析该字体进行本地预览，但仍可尝试上传由服务端校验");
    }
    return false;
  }

  async function uploadOnce(file: File, variant: LyricFontVariant, onProgress: (value: number) => void) {
    const cached = uploads.current[variant];
    if (cached?.file === file) return cached.sessionId;
    const sessionId = await uploadLyricFontFile(file, variant, onProgress);
    uploads.current[variant] = { file, sessionId };
    return sessionId;
  }

  async function handleSubmit() {
    if (savingRef.current) return;
    savingRef.current = true;
    setSaving(true);
    setEditorError("");
    let submission = pendingSave;
    try {
      if (!submission) {
        const values = await form.validateFields();
        if (!editing && !regularFile) {
          setEditorError("请先选择常规体 (.ttf / .otf) 字体文件");
          return;
        }
        const regularSessionId = regularFile ? await uploadOnce(regularFile, "regular", setRegularProgress) : undefined;
        const boldSessionId = boldFile ? await uploadOnce(boldFile, "bold", setBoldProgress) : undefined;
        const fields = {
          name: values.name,
          author: values.author ?? "",
          license: values.license ?? "",
          description: values.description ?? "",
          previewText: values.previewText ?? "",
          sortOrder: Number(values.sortOrder ?? 0),
          enabled: Boolean(values.enabled),
          regularSessionId,
          boldSessionId,
        };
        submission = {
          submissionId: crypto.randomUUID(),
          editingId: editing?.id,
          payload: editing
            ? { ...fields, clearBold: !boldFile && clearBold }
            : { ...fields, regularSessionId: regularSessionId!, id: values.id?.trim() || undefined },
        };
        setPendingSave(submission);
      }
      const saved = await saveLyricFont(submission, !!pendingSave, () => setConfirming(true));
      if (!saved) return;
      message.success(submission.editingId ? "歌词字体已更新" : "歌词字体已上传并入库");
      setPendingSave(undefined);
      setEditorOpen(false);
      await reload();
    } catch (e) {
      if (e && typeof e === "object" && "errorFields" in e) return;
      setPendingSave(undefined);
      setEditorError(errorText(e));
    } finally {
      setConfirming(false);
      savingRef.current = false;
      setSaving(false);
    }
  }

  async function handleToggleEnabled(row: LyricFontRow, checked: boolean) {
    try {
      await publishLyricFont(row.id, checked);
      message.success(checked ? "字体已上架" : "字体已下架");
      await reload();
    } catch (e) {
      message.error(errorText(e));
    }
  }

  async function handleDelete(row: LyricFontRow) {
    try {
      await deleteLyricFont(row.id);
      message.success("歌词字体已删除");
      await reload();
    } catch (e) {
      message.error(errorText(e));
    }
  }

  async function openPreviewModal(row: LyricFontRow) {
    setPreviewTarget(row);
    setPreviewInput(row.preview_text || DEFAULT_PREVIEW_TEXT);
    await ensureRowFontLoaded(row);
  }

  const columns: ColumnsType<LyricFontRow> = [
    {
      title: "字体名称",
      key: "name",
      width: 220,
      render: (_, row) => (
        <Space direction="vertical" size={2}>
          <Typography.Text strong>{row.name}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            ID: {row.id}
          </Typography.Text>
          <Space size={4} wrap>
            {row.author && <Tag>{row.author}</Tag>}
            {row.license && <Tag color="blue">{row.license}</Tag>}
          </Space>
        </Space>
      ),
    },
    {
      title: "实时歌词预览",
      key: "preview",
      width: 280,
      render: (_, row) => {
        const family = loadedFamilies[row.id];
        if (!family) {
          return (
            <Button
              size="small"
              icon={<EyeOutlined />}
              loading={loadingPreviewId === row.id}
              onClick={() => void ensureRowFontLoaded(row)}
            >
              加载字体预览
            </Button>
          );
        }
        return (
          <div style={{ fontFamily: `"${family}", sans-serif`, lineHeight: 1.5 }}>
            <div style={{ fontSize: 15, fontWeight: 400 }}>
              {row.preview_text || DEFAULT_PREVIEW_TEXT}
            </div>
            <div style={{ fontSize: 13, fontWeight: 700, opacity: 0.72 }}>
              {row.preview_text || DEFAULT_PREVIEW_TEXT}（粗体）
            </div>
          </div>
        );
      },
    },
    {
      title: "字体文件",
      key: "files",
      width: 190,
      render: (_, row) => (
        <Space direction="vertical" size={2}>
          <Typography.Text style={{ fontSize: 12 }}>
            常规：{row.regular_format.toUpperCase()} · {formatSize(row.regular_size_bytes)}
          </Typography.Text>
          <Typography.Text type={row.bold_file_id ? undefined : "secondary"} style={{ fontSize: 12 }}>
            {row.bold_file_id
              ? `粗体：${row.bold_format.toUpperCase()} · ${formatSize(row.bold_size_bytes)}`
              : "粗体：未上传（客户端自动回退）"}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: "排序",
      dataIndex: "sort_order",
      width: 80,
    },
    {
      title: "上架状态",
      key: "enabled",
      width: 100,
      render: (_, row) => (
        <Switch
          checked={Boolean(row.enabled)}
          checkedChildren="上架"
          unCheckedChildren="下架"
          onChange={(checked) => void handleToggleEnabled(row, checked)}
        />
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 190,
      render: (_, row) => (
        <Space size={4}>
          <Button type="link" size="small" onClick={() => void openPreviewModal(row)}>
            预览
          </Button>
          <Button type="link" size="small" onClick={() => openEdit(row)}>
            编辑
          </Button>
          <Popconfirm
            title="确认删除该歌词字体？"
            description="删除后客户端目录将不再返回此字体，已下载的本地缓存不受影响。"
            okText="删除"
            okButtonProps={{ danger: true }}
            cancelText="取消"
            onConfirm={() => void handleDelete(row)}
          >
            <Button type="link" size="small" danger>
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ];

  const previewTargetFamily = previewTarget ? loadedFamilies[previewTarget.id] : undefined;

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">歌词字体</h1>
            <Tag style={{ marginInlineEnd: 0 }}>客户端展示</Tag>
          </div>
          <p className="pisa-page-desc">管理在线歌词字体库、常规/粗体字重上传与上下架状态，供移动端与桌面端按需下载。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void reload()}>
            刷新
          </Button>
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
            {pendingSave ? "继续确认保存" : "上传新字体"}
          </Button>
        </div>
      </header>

      <Alert
        type="info"
        showIcon
        message="版权提示：请勿上传苹方（PingFang SC）等未获跨平台分发授权的商业字体。推荐使用思源黑体、霞鹜文楷、HarmonyOS Sans SC、MiSans、OPPO Sans 等开源或免费商用字体。"
      />

      {error && <Alert type="error" showIcon message={error} />}

      <section className="pisa-panel">
        <div className="pisa-panel-body space-y-4">
          <Space wrap>
            <Input.Search
              allowClear
              placeholder="搜索字体名称 / ID / 作者 / 协议"
              style={{ width: 260 }}
              onSearch={(val) => {
                setOffset(0);
                setKeyword(val);
              }}
            />
            <Select
              style={{ width: 120 }}
              value={enabledFilter}
              options={[
                { value: "all", label: "全部状态" },
                { value: "true", label: "已上架" },
                { value: "false", label: "已下架" },
              ]}
              onChange={(val) => {
                setOffset(0);
                setEnabledFilter(val);
              }}
            />
          </Space>

          <Table<LyricFontRow>
            rowKey="id"
            size="middle"
            bordered
            loading={loading}
            columns={columns}
            dataSource={rows}
            scroll={{ x: 960 }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showSizeChanger: true,
              showTotal: (t) => `共 ${t} 款字体`,
              onChange: (page, pageSize) => {
                setLimit(pageSize);
                setOffset((page - 1) * pageSize);
              },
            }}
          />
        </div>
      </section>

      <Modal
        open={editorOpen}
        width={MODAL_WIDTH.md}
        title={<ModalTitle title={editing ? "编辑歌词字体" : "上传新歌词字体"} />}
        confirmLoading={saving}
        okText={pendingSave && !saving ? "再次确认" : editing ? "保存修改" : "上传并创建"}
        cancelText="取消"
        maskClosable={!saving}
        onCancel={() => !saving && setEditorOpen(false)}
        onOk={() => void handleSubmit()}
      >
        <Space direction="vertical" size={12} style={{ width: "100%" }}>
          {editorError && <Alert type="error" showIcon message={editorError} />}
          {pendingSave && (confirming || !saving) && (
            <Alert
              type="info"
              showIcon
              message={confirming ? "正在查询保存结果" : "保存结果暂未确认，可再次确认"}
              description="再次确认会复用已上传的文件。"
            />
          )}

          <Form form={form} layout="vertical" disabled={saving || !!pendingSave}>
            <Form.Item
              label="字体名称"
              name="name"
              rules={[{ required: true, message: "请输入字体名称" }]}
            >
              <Input maxLength={100} placeholder="例如：霞鹜文楷 / 思源黑体" />
            </Form.Item>

            <Form.Item
              label="字体 ID（可选）"
              name="id"
              extra="仅支持 2-48 位小写字母、数字、下划线或连字符；留空自动生成。"
              rules={[
                {
                  pattern: /^$|^[a-z0-9][a-z0-9_-]{1,47}$/,
                  message: "ID 格式非法",
                },
              ]}
            >
              <Input maxLength={48} disabled={Boolean(editing)} placeholder="例如：lxgw-wenkai" />
            </Form.Item>

            <Space style={{ width: "100%" }} size={12} wrap>
              <Form.Item label="作者 / 厂商" name="author" style={{ width: 220 }}>
                <Input maxLength={100} placeholder="例如：落霞孤鹜" />
              </Form.Item>
              <Form.Item label="授权协议" name="license" style={{ width: 220 }}>
                <Input maxLength={100} placeholder="例如：SIL OFL 1.1 / 免费商用" />
              </Form.Item>
              <Form.Item label="排序权重" name="sortOrder" style={{ width: 120 }}>
                <InputNumber min={0} max={1000000} style={{ width: "100%" }} />
              </Form.Item>
            </Space>

            <Form.Item label="简介" name="description">
              <Input.TextArea rows={2} maxLength={300} placeholder="简述字体风格、适用场景或字重特点" />
            </Form.Item>

            <Form.Item label="预览歌词文案" name="previewText">
              <Input maxLength={200} placeholder={DEFAULT_PREVIEW_TEXT} />
            </Form.Item>

            <Form.Item label="常规体文件（.ttf / .otf，≤25MB）" required={!editing}>
              <Space direction="vertical" size={6} style={{ width: "100%" }}>
                <Upload
                  accept=".ttf,.otf"
                  maxCount={1}
                  showUploadList={false}
                  beforeUpload={(file) => handleSelectLocalFile(file, "regular")}
                >
                  <Button icon={<UploadOutlined />}>
                    {regularFile
                      ? `已选：${regularFile.name}（${formatSize(regularFile.size)}）`
                      : editing
                        ? `替换常规体（当前 ${editing.regular_format.toUpperCase()} · ${formatSize(editing.regular_size_bytes)}）`
                        : "选择常规体字体文件"}
                  </Button>
                </Upload>
                {saving && regularFile && regularProgress > 0 && (
                  <Progress percent={Math.round(regularProgress)} size="small" />
                )}
              </Space>
            </Form.Item>

            <Form.Item label="粗体文件（选填，不传时客户端自动回退）">
              <Space direction="vertical" size={6} style={{ width: "100%" }}>
                <Space wrap>
                  <Upload
                    accept=".ttf,.otf"
                    maxCount={1}
                    showUploadList={false}
                    beforeUpload={(file) => handleSelectLocalFile(file, "bold")}
                  >
                    <Button icon={<UploadOutlined />}>
                      {boldFile
                        ? `已选：${boldFile.name}（${formatSize(boldFile.size)}）`
                        : editing?.bold_file_id
                          ? `替换粗体（当前 ${editing.bold_format.toUpperCase()} · ${formatSize(editing.bold_size_bytes)}）`
                          : "选择粗体字体文件"}
                    </Button>
                  </Upload>
                  {editing?.bold_file_id && !boldFile && (
                    <Checkbox checked={clearBold} onChange={(e) => setClearBold(e.target.checked)}>
                      清除现有粗体
                    </Checkbox>
                  )}
                </Space>
                {saving && boldFile && boldProgress > 0 && (
                  <Progress percent={Math.round(boldProgress)} size="small" />
                )}
              </Space>
            </Form.Item>

            <Form.Item label="立即上架" name="enabled" valuePropName="checked">
              <Switch checkedChildren="上架" unCheckedChildren="下架" />
            </Form.Item>
          </Form>

          {localPreviewFamily && (
            <div
              style={{
                padding: 16,
                borderRadius: 12,
                background: "linear-gradient(135deg, #1b2230, #0f172a)",
                color: "#fff",
                fontFamily: `"${localPreviewFamily}", sans-serif`,
              }}
            >
              <div style={{ fontSize: 12, opacity: 0.65, marginBottom: 8 }}>实时歌词预览</div>
              <div style={{ fontSize: 20, fontWeight: 400, lineHeight: 1.5 }}>
                {previewTextWatch || DEFAULT_PREVIEW_TEXT}
              </div>
              <div style={{ fontSize: 22, fontWeight: 700, lineHeight: 1.5, marginTop: 4 }}>
                {previewTextWatch || DEFAULT_PREVIEW_TEXT}
                {!localPreviewBoldReady && (
                  <span style={{ fontSize: 11, fontWeight: 400, opacity: 0.6, marginLeft: 8 }}>
                    （合成粗体预览）
                  </span>
                )}
              </div>
            </div>
          )}
        </Space>
      </Modal>

      <Modal
        open={Boolean(previewTarget)}
        width={600}
        footer={null}
        title={<ModalTitle title={previewTarget ? `字体预览：${previewTarget.name}` : "字体预览"} />}
        onCancel={() => setPreviewTarget(null)}
      >
        <Space direction="vertical" size={12} style={{ width: "100%" }}>
          <Input
            value={previewInput}
            onChange={(e) => setPreviewInput(e.target.value)}
            placeholder="输入任意歌词测试渲染效果"
          />
          <div
            style={{
              padding: 24,
              borderRadius: 14,
              background: "linear-gradient(135deg, #1e293b, #0f172a)",
              color: "#fff",
              fontFamily: previewTargetFamily ? `"${previewTargetFamily}", sans-serif` : undefined,
            }}
          >
            {previewTargetFamily ? (
              <>
                <div style={{ fontSize: 15, opacity: 0.55, marginBottom: 8 }}>
                  {previewInput || DEFAULT_PREVIEW_TEXT}
                </div>
                <div style={{ fontSize: 24, fontWeight: 700, lineHeight: 1.4 }}>
                  {previewInput || DEFAULT_PREVIEW_TEXT}
                </div>
                <div style={{ fontSize: 14, opacity: 0.7, marginTop: 8 }}>
                  When the music fades away, we still hear it clearly.
                </div>
              </>
            ) : (
              <Typography.Text style={{ color: "#cbd5e1" }}>正在加载字体文件...</Typography.Text>
            )}
          </div>
        </Space>
      </Modal>
    </div>
  );
}
