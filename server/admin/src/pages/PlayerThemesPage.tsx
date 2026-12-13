import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Modal, Popconfirm, Progress, Select, Space, Switch, Table, Tabs, Tag, Typography, Upload, message } from "antd";
import { PlusOutlined, ReloadOutlined, UploadOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import { listThemes, listThemeCategories, saveThemeCategory, deleteThemeCategory, listThemeVersions, publishTheme, editTheme, uploadThemePackage, type ThemeCategory, type ThemeRow, type ThemeVersion } from "../api/playerThemes";
import { ThemeComposer } from "../components/playerThemes/ThemeComposer";
import { MODAL_WIDTH } from "../constants/theme";
import { ModalTitle } from "../components/ui/ModalTitle";

function manifest(v: ThemeVersion | null) {
  try {
    return JSON.parse(v?.manifest_json ?? "{}") as { name?: string; description?: string };
  } catch {
    return {};
  }
}

function errorText(e: unknown) {
  return e instanceof Error ? e.message : "操作失败";
}

export default function PlayerThemesPage() {
  const [rows, setRows] = useState<ThemeRow[]>([]);
  const [categories, setCategories] = useState<ThemeCategory[]>([]);
  const [offset, setOffset] = useState(0);
  const [limit, setLimit] = useState(20);
  const [total, setTotal] = useState(0);
  const [keyword, setKeyword] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [uploadOpen, setUploadOpen] = useState(false);
  const [composerOpen, setComposerOpen] = useState(false);
  const [file, setFile] = useState<File>();
  const [uploadCategory, setUploadCategory] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [progress, setProgress] = useState(0);
  const [uploadError, setUploadError] = useState("");
  const [categoryEdit, setCategoryEdit] = useState<ThemeCategory | null>();
  const [themeEdit, setThemeEdit] = useState<ThemeRow | null>(null);
  const [history, setHistory] = useState<ThemeRow | null>(null);
  const [versions, setVersions] = useState<ThemeVersion[]>([]);
  const [versionTotal, setVersionTotal] = useState(0);
  const [versionOffset, setVersionOffset] = useState(0);
  const [categoryForm] = Form.useForm();
  const [themeForm] = Form.useForm();

  const reload = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const [result, cat] = await Promise.all([listThemes(offset, limit, keyword), listThemeCategories()]);
      setRows(result.list);
      setTotal(result.total);
      setCategories(cat);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setLoading(false);
    }
  }, [offset, limit, keyword]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const categoryOptions = [{ value: "all", label: "全部" }, ...categories.map((c) => ({ value: c.id, label: c.label }))];

  async function upload(f: File, category?: string) {
    setBusy(true);
    setProgress(0);
    setUploadError("");
    try {
      const result = await uploadThemePackage(f, category, setProgress);
      message.success(`主题 ${result.theme_id} V${result.version} 已校验并保存为草稿`);
      setUploadOpen(false);
      setComposerOpen(false);
      setFile(undefined);
      await reload();
    } catch (e) {
      setUploadError(errorText(e));
      throw e;
    } finally {
      setBusy(false);
    }
  }

  async function loadHistory(row: ThemeRow, off = 0) {
    setHistory(row);
    setVersionOffset(off);
    try {
      const res = await listThemeVersions(row.id, off, 20);
      setVersions(res.list);
      setVersionTotal(res.total);
    } catch (e) {
      message.error(errorText(e));
    }
  }

  async function release(row: ThemeRow, enabled: boolean, version?: number) {
    try {
      const updated = await publishTheme(row.id, enabled, version);
      message.success(enabled ? "版本已发布" : "主题已下架");
      await reload();
      if (history?.id === row.id) await loadHistory({ ...row, ...updated }, versionOffset);
    } catch (e) {
      message.error(errorText(e));
    }
  }

  function openCategory(row: ThemeCategory | null) {
    categoryForm.setFieldsValue(
      row
        ? { id: row.id, label: row.label, sortOrder: Number(row.sort_order), enabled: !!Number(row.enabled) }
        : { id: "", label: "", sortOrder: 0, enabled: true },
    );
    setCategoryEdit(row);
  }

  function openTheme(row: ThemeRow) {
    themeForm.setFieldsValue({ categoryId: row.category_id, sortOrder: Number(row.sort_order) });
    setThemeEdit(row);
  }

  const columns: ColumnsType<ThemeRow> = [
    {
      title: "主题",
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Typography.Text strong>{manifest(row.latest).name || row.id}</Typography.Text>
          <Typography.Text type="secondary" className="pisa-mono">{row.id}</Typography.Text>
        </Space>
      ),
    },
    { title: "分类", dataIndex: "category_id", render: (v) => categoryOptions.find((c) => c.value === v)?.label || v },
    { title: "最新版本", render: (_, r) => (r.latest ? `V${r.latest.version}` : "—") },
    {
      title: "当前发布",
      render: (_, r) =>
        Number(r.enabled) ? (
          <Tag color="success">V{r.published_version} 已上架</Tag>
        ) : (
          <Tag>{Number(r.published_version) > 0 ? "已下架" : "草稿"}</Tag>
        ),
    },
    { title: "最低 App", render: (_, r) => r.latest?.min_app_version_code ?? "—" },
    { title: "排序", dataIndex: "sort_order" },
    {
      title: "操作",
      render: (_, r) => (
        <Space wrap>
          <Button type="link" size="small" onClick={() => openTheme(r)}>配置</Button>
          <Button type="link" size="small" onClick={() => void loadHistory(r)}>版本管理</Button>
          {Number(r.enabled) ? (
            <Popconfirm title="确认下架？已安装主题不受影响" onConfirm={() => release(r, false)}>
              <Button type="link" size="small" danger>下架</Button>
            </Popconfirm>
          ) : (
            r.latest && (
              <Popconfirm title={`确认发布 V${r.latest.version}？`} onConfirm={() => release(r, true, r.latest!.version)}>
                <Button type="link" size="small">上架</Button>
              </Popconfirm>
            )
          )}
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">播放器主题</h1>
            <Tag style={{ marginInlineEnd: 0 }}>客户端展示</Tag>
          </div>
          <p className="pisa-page-desc">管理在线主题、分类与历史版本，游客可免费下载。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void reload()}>
            刷新
          </Button>
          <Button
            icon={<UploadOutlined />}
            onClick={() => {
              setFile(undefined);
              setUploadCategory(undefined);
              setUploadError("");
              setUploadOpen(true);
            }}
          >
            上传主题包
          </Button>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => {
              setUploadError("");
              setComposerOpen(true);
            }}
          >
            可视化搭配
          </Button>
        </div>
      </header>

      {error && <Alert type="error" showIcon message={error} />}

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <Tabs
            items={[
              {
                key: "themes",
                label: "主题管理",
                children: (
                  <div className="space-y-3">
                    <Input.Search
                      allowClear
                      placeholder="搜索主题 ID"
                      onSearch={(v) => {
                        setOffset(0);
                        setKeyword(v);
                      }}
                      style={{ width: 280 }}
                    />
                    <Table
                      rowKey="id"
                      size="middle"
                      bordered
                      columns={columns}
                      dataSource={rows}
                      loading={loading}
                      pagination={{
                        current: Math.floor(offset / limit) + 1,
                        pageSize: limit,
                        total,
                        showSizeChanger: true,
                        onChange: (p, s) => {
                          setOffset((p - 1) * s);
                          setLimit(s);
                        },
                      }}
                    />
                  </div>
                ),
              },
              {
                key: "categories",
                label: "分类管理",
                children: (
                  <div className="space-y-3">
                    <Button type="primary" icon={<PlusOutlined />} onClick={() => openCategory(null)}>
                      新增分类
                    </Button>
                    <Table
                      rowKey="id"
                      size="middle"
                      bordered
                      dataSource={categories}
                      pagination={false}
                      columns={[
                        { title: "分类 ID", dataIndex: "id" },
                        { title: "名称", dataIndex: "label" },
                        { title: "排序", dataIndex: "sort_order" },
                        {
                          title: "状态",
                          render: (_, r) => (
                            <Tag color={Number(r.enabled) ? "success" : "default"}>
                              {Number(r.enabled) ? "已启用" : "已停用"}
                            </Tag>
                          ),
                        },
                        {
                          title: "操作",
                          render: (_, r) => (
                            <Space>
                              <Button type="link" size="small" onClick={() => openCategory(r)}>编辑</Button>
                              <Popconfirm
                                title="删除分类？有主题引用时不可删除"
                                onConfirm={async () => {
                                  try {
                                    await deleteThemeCategory(r.id);
                                    await reload();
                                  } catch (e) {
                                    message.error(errorText(e));
                                  }
                                }}
                              >
                                <Button type="link" size="small" danger>删除</Button>
                              </Popconfirm>
                            </Space>
                          ),
                        },
                      ]}
                    />
                  </div>
                ),
              },
            ]}
          />
        </div>
      </section>

      <Modal
        title={<ModalTitle title="上传 ZIP 主题包" />}
        open={uploadOpen}
        width={MODAL_WIDTH.sm}
        onCancel={() => !busy && setUploadOpen(false)}
        onOk={() => file && upload(file, uploadCategory).catch(() => undefined)}
        okText="上传并校验"
        okButtonProps={{ disabled: !file }}
        confirmLoading={busy}
        closable={!busy}
        maskClosable={!busy}
      >
        <Space direction="vertical" className="w-full pt-2">
          <Alert type="info" showIcon message="上传后保存为草稿，不会自动上架；Server 将回读 ZIP 并校验全部内容。" />
          <Upload
            accept=".zip"
            maxCount={1}
            disabled={busy}
            fileList={file ? [{ uid: "-1", name: file.name, status: "done" }] : []}
            beforeUpload={(f) => {
              setFile(f);
              return false;
            }}
            onRemove={() => {
              setFile(undefined);
            }}
          >
            <Button icon={<UploadOutlined />} disabled={busy}>选择 ZIP 主题包</Button>
          </Upload>
          <Select
            allowClear
            placeholder="沿用包内分类（可覆盖）"
            style={{ width: "100%" }}
            value={uploadCategory}
            onChange={setUploadCategory}
            options={categoryOptions}
          />
          {busy && <Progress percent={progress} status="active" format={(p) => (p === 100 ? "服务端校验中" : `${p}%`)} />}
          {uploadError && <Alert type="error" showIcon message={uploadError} />}
        </Space>
      </Modal>

      <Modal
        title={<ModalTitle title="可视化搭配主题" />}
        open={composerOpen}
        width={MODAL_WIDTH.xl}
        footer={null}
        destroyOnClose
        onCancel={() => {
          if (!busy) {
            Modal.confirm({ title: "放弃当前搭配？", onOk: () => setComposerOpen(false) });
          }
        }}
        maskClosable={false}
        closable={!busy}
      >
        {busy && <Progress percent={progress} status="active" format={(p) => (p === 100 ? "服务端校验中" : `${p}%`)} />}
        <ThemeComposer categories={categories} busy={busy} onCreate={upload} />
      </Modal>

      <Modal
        title={<ModalTitle title={categoryEdit ? "编辑分类" : "新增分类"} />}
        open={categoryEdit !== undefined}
        width={MODAL_WIDTH.sm}
        onCancel={() => setCategoryEdit(undefined)}
        onOk={async () => {
          try {
            await saveThemeCategory(await categoryForm.validateFields());
            setCategoryEdit(undefined);
            await reload();
          } catch (e) {
            message.error(errorText(e));
          }
        }}
      >
        <Form form={categoryForm} layout="vertical" className="pt-2">
          <Form.Item name="id" label="分类 ID" rules={[{ required: true, pattern: /^[a-z0-9][a-z0-9_-]{0,47}$/ }]}>
            <Input disabled={!!categoryEdit} />
          </Form.Item>
          <Form.Item name="label" label="分类名称" rules={[{ required: true }]}>
            <Input />
          </Form.Item>
          <Form.Item name="sortOrder" label="排序">
            <InputNumber min={0} precision={0} style={{ width: "100%" }} />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch checkedChildren="开启" unCheckedChildren="关闭" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={<ModalTitle title="主题配置" />}
        open={!!themeEdit}
        width={MODAL_WIDTH.sm}
        onCancel={() => setThemeEdit(null)}
        onOk={async () => {
          if (!themeEdit) return;
          try {
            const v = await themeForm.validateFields();
            await editTheme(themeEdit.id, v.categoryId, v.sortOrder);
            setThemeEdit(null);
            await reload();
          } catch (e) {
            message.error(errorText(e));
          }
        }}
      >
        <Form form={themeForm} layout="vertical" className="pt-2">
          <Form.Item name="categoryId" label="分类" rules={[{ required: true }]}>
            <Select options={categoryOptions} />
          </Form.Item>
          <Form.Item name="sortOrder" label="排序">
            <InputNumber min={0} precision={0} style={{ width: "100%" }} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={<ModalTitle title="版本管理" idText={history?.id} />}
        open={!!history}
        onCancel={() => setHistory(null)}
        footer={null}
        width={MODAL_WIDTH.lg}
      >
        <Alert type="info" showIcon message="发布或回滚仅切换在线版本，不会删除历史包。已安装主题不强制降级。" className="mb-3" />
        <Table
          rowKey="version"
          size="small"
          bordered
          dataSource={versions}
          pagination={{
            current: Math.floor(versionOffset / 20) + 1,
            pageSize: 20,
            total: versionTotal,
            onChange: (p) => history && void loadHistory(history, (p - 1) * 20),
            showSizeChanger: false,
          }}
          columns={[
            { title: "版本", render: (_, v) => `V${v.version}` },
            { title: "大小", render: (_, v) => `${(v.size_bytes / 1024).toFixed(1)} KiB` },
            { title: "最低 App", dataIndex: "min_app_version_code" },
            {
              title: "SHA-256",
              render: (_, v) => <Typography.Text copyable={{ text: v.sha256 }}>{v.sha256.slice(0, 12)}…</Typography.Text>,
            },
            {
              title: "状态",
              render: (_, v) =>
                history && Number(history.enabled) && Number(history.published_version) === Number(v.version) ? (
                  <Tag color="success">已发布</Tag>
                ) : (
                  <Tag>历史/草稿</Tag>
                ),
            },
            {
              title: "操作",
              render: (_, v) => (
                <Popconfirm
                  title={`确认切换到 V${v.version}？`}
                  onConfirm={() => history && release(history, true, v.version)}
                >
                  <Button
                    type="link"
                    size="small"
                    disabled={!!history && Number(history.enabled) === 1 && Number(history.published_version) === Number(v.version)}
                  >
                    发布 / 回滚
                  </Button>
                </Popconfirm>
              ),
            },
          ]}
        />
      </Modal>
    </div>
  );
}
