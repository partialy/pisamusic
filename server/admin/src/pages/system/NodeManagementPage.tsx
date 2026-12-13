import { useEffect, useRef, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Popconfirm, Space, Switch, Table, Tag, Tooltip, message } from "antd";
import { DeleteOutlined, ReloadOutlined, SaveOutlined, ThunderboltOutlined } from "@ant-design/icons";
import { fetchNodes, saveNodes, takeoverMaster, probeNode, type NodeConfig, type DeploymentNode } from "../../api/nodes";

export default function NodeManagementPage() {
  const [data, setData] = useState<NodeConfig | null>(null);
  const [live, setLive] = useState<NodeConfig | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [dirty, setDirty] = useState(false);
  const [msg, context] = message.useMessage();
  const editing = useRef(false);
  const saving = useRef(false);
  const mounted = useRef(true);
  const generation = useRef(0);
  const stoppedIds = useRef<string[]>([]);

  function accept(next: NodeConfig) {
    setData(next);
    setLive(next);
    setDirty(false);
    editing.current = false;
    stoppedIds.current = [];
    setError("");
  }

  async function refresh() {
    generation.current++;
    saving.current = true;
    setBusy(true);
    try {
      accept(await fetchNodes());
    } catch (e) {
      setError(e instanceof Error ? e.message : "节点查询失败");
    } finally {
      saving.current = false;
      setBusy(false);
    }
  }

  useEffect(() => {
    mounted.current = true;
    void refresh();
    let pending = false;
    const timer = setInterval(async () => {
      if (pending || saving.current) return;
      pending = true;
      const requestGeneration = generation.current;
      try {
        const next = await fetchNodes();
        if (!mounted.current || saving.current || generation.current !== requestGeneration) return;
        setLive(next);
        if (!editing.current) accept(next);
      } catch {
        // ignore background poll errors
      } finally {
        pending = false;
      }
    }, 5000);
    return () => {
      mounted.current = false;
      clearInterval(timer);
    };
  }, []);

  const change = (patch: Partial<NodeConfig>) => {
    editing.current = true;
    setDirty(true);
    setData((old) => (old ? { ...old, ...patch } : old));
  };

  const edit = (id: string, patch: Partial<DeploymentNode>) => {
    editing.current = true;
    setDirty(true);
    setData((old) =>
      old ? { ...old, workers: old.workers.map((n) => (n.id === id ? { ...n, ...patch } : n)) } : old,
    );
  };

  async function save() {
    if (!data) return;
    generation.current++;
    saving.current = true;
    setBusy(true);
    try {
      accept(await saveNodes(data, stoppedIds.current));
      msg.success("配置已生效，无需重启");
    } catch (e) {
      msg.error(e instanceof Error ? e.message : "保存失败");
    } finally {
      saving.current = false;
      setBusy(false);
    }
  }

  async function takeover() {
    generation.current++;
    saving.current = true;
    setBusy(true);
    try {
      accept(await takeoverMaster());
      msg.success("已切换为主机独占取链");
    } catch (e) {
      msg.error(e instanceof Error ? e.message : "接管失败");
    } finally {
      saving.current = false;
      setBusy(false);
    }
  }

  async function probe(id: string) {
    try {
      const health = await probeNode(id);
      setLive((old) =>
        old ? { ...old, workers: old.workers.map((n) => (n.id === id ? { ...n, health } : n)) } : old,
      );
      msg.info(health.online ? "节点在线" : "探测失败");
    } catch (e) {
      msg.error(e instanceof Error ? e.message : "探测失败");
    }
  }

  const current = (id: string) => live?.workers.find((n) => n.id === id);

  return (
    <div className="pisa-page">
      {context}
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">节点管理</h1>
            <Tag color={live?.localEnabled ? "green" : "default"} style={{ marginInlineEnd: 0 }}>
              {live?.localEnabled ? "主机取链已启用" : "主机取链已停用"}
            </Tag>
            <Tag style={{ marginInlineEnd: 0 }}>从机 {live?.workers.length ?? 0} 台</Tag>
            <Tag color="processing" style={{ marginInlineEnd: 0 }}>
              在线 {live?.workers.filter((n) => n.health?.online).length ?? 0} 台
            </Tag>
            {dirty && <Tag color="warning" style={{ marginInlineEnd: 0 }}>有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">
            管理主从取链调度策略、心跳探测参数与从机节点状态。
          </p>
        </div>
        <div className="pisa-page-actions">
          <Popconfirm
            title="立即接管全部取链？"
            description="将启用主机、停用所有从机并放弃未保存草稿；已发出的请求自然完成。"
            onConfirm={() => void takeover()}
          >
            <Button icon={<ThunderboltOutlined />} disabled={busy}>
              主机独占接管
            </Button>
          </Popconfirm>
          <Popconfirm
            title="刷新将放弃未保存的修改"
            disabled={!dirty}
            onConfirm={() => void refresh()}
          >
            <Button
              icon={<ReloadOutlined />}
              loading={busy}
              onClick={() => {
                if (!dirty) void refresh();
              }}
            >
              刷新
            </Button>
          </Popconfirm>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={busy}
            disabled={!dirty || !data}
            onClick={() => void save()}
          >
            保存配置
          </Button>
        </div>
      </header>

      {error && <Alert type="warning" message={error} showIcon />}

      {data && (
        <>
          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">调度与心跳配置</h2>
            </div>
            <div className="pisa-panel-body space-y-4">
              <Alert
                type="info"
                showIcon
                message="从机启动后自动注册，首次注册默认停用。客户端始终访问主机；全部取链节点不可用时返回 503。"
              />
              {dirty && live && live.revision !== data.revision && (
                <Alert
                  type="warning"
                  showIcon
                  message="节点配置已发生变化，请刷新后重新编辑；主机独占接管不受草稿版本影响。"
                />
              )}
              <Form layout="vertical" disabled={busy}>
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
                  <Form.Item label="主机参与取链" className="!mb-0">
                    <Switch
                      checkedChildren="开启"
                      unCheckedChildren="关闭"
                      checked={data.localEnabled}
                      onChange={(localEnabled) => change({ localEnabled })}
                    />
                  </Form.Item>
                  <Form.Item label="心跳探测" className="!mb-0">
                    <Switch
                      checkedChildren="开启"
                      unCheckedChildren="关闭"
                      checked={data.heartbeatEnabled}
                      onChange={(heartbeatEnabled) => change({ heartbeatEnabled })}
                    />
                  </Form.Item>
                  <Form.Item label="探测间隔" className="!mb-0">
                    <InputNumber
                      min={1}
                      max={300}
                      step={1}
                      addonAfter="秒"
                      style={{ width: "100%" }}
                      value={data.intervalMs / 1000}
                      onChange={(v) => v != null && change({ intervalMs: Math.round(v * 1000) })}
                    />
                  </Form.Item>
                  <Form.Item label="探测超时" className="!mb-0">
                    <InputNumber
                      min={0.2}
                      max={30}
                      step={0.1}
                      addonAfter="秒"
                      style={{ width: "100%" }}
                      value={data.probeTimeoutMs / 1000}
                      onChange={(v) => v != null && change({ probeTimeoutMs: Math.round(v * 1000) })}
                    />
                  </Form.Item>
                  <Form.Item label="取链超时" className="!mb-0">
                    <InputNumber
                      min={1}
                      max={45}
                      step={1}
                      addonAfter="秒"
                      style={{ width: "100%" }}
                      value={data.requestTimeoutMs / 1000}
                      onChange={(v) => v != null && change({ requestTimeoutMs: Math.round(v * 1000) })}
                    />
                  </Form.Item>
                </div>
              </Form>
            </div>
          </section>

          <section className="pisa-panel">
            <div className="pisa-panel-head">
              <h2 className="pisa-panel-title">从机节点列表</h2>
            </div>
            <div className="pisa-panel-body">
              <Table<DeploymentNode>
                rowKey="id"
                size="middle"
                bordered
                pagination={false}
                scroll={{ x: 900 }}
                dataSource={data.workers}
                locale={{ emptyText: "暂无从机，配置环境变量并启动从机即可自动注册" }}
                columns={[
                  { title: "节点 ID", dataIndex: "id" },
                  {
                    title: "名称",
                    render: (_, n) => (
                      <Input
                        size="small"
                        disabled={busy}
                        maxLength={80}
                        value={n.name}
                        onChange={(e) => edit(n.id, { name: e.target.value })}
                      />
                    ),
                  },
                  { title: "组网地址", render: (_, n) => `${n.ip}:${n.port}` },
                  {
                    title: "状态",
                    render: (_, n) => {
                      const h = current(n.id)?.health;
                      return (
                        <Space direction="vertical" size={2}>
                          {h?.online ? <Tag color="green">在线</Tag> : h ? <Tag color="red">离线</Tag> : <Tag>未知</Tag>}
                          {live?.heartbeatEnabled === false && <Tag>探测关闭</Tag>}
                          {h && (
                            <span className="pisa-text-secondary text-xs">
                              {new Date(h.checkedAt).toLocaleTimeString()} · {h.latencyMs} ms
                            </span>
                          )}
                        </Space>
                      );
                    },
                  },
                  {
                    title: "共享服务",
                    render: (_, n) => {
                      const h = current(n.id)?.health;
                      return (
                        <Space direction="vertical" size={2}>
                          <Tag color={h?.mysqlReady ? "green" : undefined}>
                            MySQL {h?.mysqlReady === undefined ? "未知" : h.mysqlReady ? "正常" : "异常"}
                          </Tag>
                          <Tag color={h?.redisReady ? "green" : undefined}>
                            Redis {h?.redisReady === undefined ? "未知" : h.redisReady ? "正常" : "异常"}
                          </Tag>
                        </Space>
                      );
                    },
                  },
                  { title: "在途任务", render: (_, n) => current(n.id)?.health?.active ?? "—" },
                  {
                    title: "代理取链",
                    render: (_, n) => (
                      <Switch
                        disabled={busy}
                        size="small"
                        checked={n.enabled}
                        onChange={(enabled) => edit(n.id, { enabled })}
                      />
                    ),
                  },
                  {
                    title: "操作",
                    render: (_, n) => (
                      <Space>
                        <Tooltip title="立即探测">
                          <Button type="link" size="small" icon={<ReloadOutlined />} onClick={() => void probe(n.id)} />
                        </Tooltip>
                        <Popconfirm
                          title="确认从机进程已停止？"
                          description="必须先保存停用配置，再停止从机进程。移除后请保存配置。"
                          onConfirm={() => {
                            stoppedIds.current = [...stoppedIds.current, n.id];
                            change({ workers: data.workers.filter((w) => w.id !== n.id) });
                          }}
                        >
                          <Tooltip title={current(n.id)?.enabled ? "请先停用并保存" : "移除已停机节点"}>
                            <Button
                              type="link"
                              danger
                              size="small"
                              disabled={busy || !!current(n.id)?.enabled}
                              icon={<DeleteOutlined />}
                            />
                          </Tooltip>
                        </Popconfirm>
                      </Space>
                    ),
                  },
                ]}
              />
            </div>
          </section>
        </>
      )}
    </div>
  );
}
