import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Alert,
  Button,
  Checkbox,
  InputNumber,
  Popconfirm,
  Table,
  Tag,
  Tooltip,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  PlusOutlined,
  ReloadOutlined,
  SaveOutlined,
  UndoOutlined,
} from "@ant-design/icons";
import {
  fetchListeningLevelConfig,
  ListeningLevelVersionConflictError,
  saveListeningLevelConfig,
} from "../../api/listening";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type { ListeningLevelConfig, ListeningLevelRule } from "../../types/listening";

type Props = {
  themeColor: string;
};

type DraftRule = {
  level: number;
  minMinutes: string;
  maxMinutes: string | null;
};

type ListeningLevelsTabState = {
  baseVersion: number;
  draftRules: DraftRule[];
};

type RuleValidationResult =
  | { rules: ListeningLevelRule[]; error: null }
  | { rules: null; error: string };

function rulesToDraft(rules: ListeningLevelRule[]): DraftRule[] {
  return rules.map((rule) => ({
    level: rule.level,
    minMinutes: String(rule.minMinutes),
    maxMinutes: rule.maxMinutes === null ? null : String(rule.maxMinutes),
  }));
}

function reindexRules(rules: DraftRule[]): DraftRule[] {
  return rules.map((rule, index) => ({ ...rule, level: index + 1 }));
}

function readMinute(value: string): number | null {
  if (!/^\d+$/.test(value)) return null;
  const minute = Number(value);
  return Number.isSafeInteger(minute) && minute >= 0 ? minute : null;
}

function validateRules(rules: DraftRule[]): RuleValidationResult {
  if (rules.length === 0) return { rules: null, error: "至少需要保留一个等级。" };
  const parsedRules: ListeningLevelRule[] = [];
  for (let index = 0; index < rules.length; index += 1) {
    const rule = rules[index];
    const minMinutes = readMinute(rule.minMinutes);
    const maxMinutes = rule.maxMinutes === null ? null : readMinute(rule.maxMinutes);
    const previous = parsedRules[index - 1];
    if (minMinutes === null) {
      return { rules: null, error: `Lv ${rule.level} 的起始分钟必须是非负整数。` };
    }
    if (index === 0 && minMinutes !== 0) return { rules: null, error: "Lv 1 必须从 0 分钟开始。" };
    if (rule.maxMinutes !== null && (maxMinutes === null || maxMinutes < minMinutes)) {
      return { rules: null, error: `Lv ${rule.level} 的结束分钟必须是不小于起始分钟的整数。` };
    }
    if (index < rules.length - 1 && maxMinutes === null) {
      return { rules: null, error: "只有最后一级可以设置为无上限。" };
    }
    if (index > 0 && (previous.maxMinutes === null || minMinutes !== previous.maxMinutes + 1)) {
      return { rules: null, error: "等级区间必须连续且不能重叠。" };
    }
    parsedRules.push({ level: rule.level, minMinutes, maxMinutes });
  }
  return parsedRules[parsedRules.length - 1].maxMinutes === null
    ? { rules: parsedRules, error: null }
    : { rules: null, error: "最后一级必须设置为无上限。" };
}

function formatDurationSpan(minStr: string, maxStr: string | null): string {
  const min = readMinute(minStr);
  if (min === null) return "-";
  if (maxStr === null) {
    const minHour = (min / 60).toFixed(1);
    return `${min} 分钟以上（≥ ${minHour} 小时，无上限）`;
  }
  const max = readMinute(maxStr);
  if (max === null || max < min) return "-";
  const span = max - min + 1;
  const spanHour = (span / 60).toFixed(1);
  return `${min} ~ ${max} 分钟（共 ${span} 分钟 ≈ ${spanHour} 小时）`;
}

export default function ListeningLevelsTab({ themeColor: _ }: Props) {
  const { registerPageActions, getTabState, setTabState, clearTabState, setTabDirty } =
    useAdminLayout();
  const initialSavedDraftRef = useRef<ListeningLevelsTabState | undefined>(
    getTabState<ListeningLevelsTabState>("listeningLevels"),
  );

  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [config, setConfig] = useState<ListeningLevelConfig | null>(null);
  const [draftRules, setDraftRules] = useState<DraftRule[]>(
    () => initialSavedDraftRef.current?.draftRules ?? [],
  );
  const [error, setError] = useState<string | null>(null);
  const requestIdRef = useRef(0);
  const activeRequestRef = useRef<AbortController | null>(null);

  const loadConfig = useCallback(
    async (preserveDraft = false) => {
      activeRequestRef.current?.abort();
      const controller = new AbortController();
      activeRequestRef.current = controller;
      const requestId = ++requestIdRef.current;
      setLoading(true);
      setError(null);
      try {
        const next = await fetchListeningLevelConfig(controller.signal);
        if (controller.signal.aborted || requestId !== requestIdRef.current) return;
        setConfig(next);
        const savedDraft = preserveDraft ? initialSavedDraftRef.current : undefined;
        if (savedDraft && savedDraft.baseVersion === next.version && savedDraft.draftRules.length > 0) {
          setDraftRules(savedDraft.draftRules);
        } else {
          setDraftRules(rulesToDraft(next.rules));
          clearTabState("listeningLevels");
          setTabDirty("listeningLevels", false);
        }
        initialSavedDraftRef.current = undefined;
      } catch (reason) {
        if (controller.signal.aborted || requestId !== requestIdRef.current) return;
        setError(reason instanceof Error ? reason.message : "听歌等级配置加载失败");
      } finally {
        if (controller.signal.aborted || requestId !== requestIdRef.current) return;
        if (activeRequestRef.current === controller) activeRequestRef.current = null;
        setLoading(false);
      }
    },
    [clearTabState, setTabDirty],
  );

  useEffect(() => {
    void loadConfig(true);
    return () => {
      activeRequestRef.current?.abort();
      activeRequestRef.current = null;
      requestIdRef.current += 1;
    };
  }, [loadConfig]);

  useEffect(() => {
    registerPageActions({ refresh: () => loadConfig(false) });
    return () => registerPageActions(null);
  }, [loadConfig, registerPageActions]);

  const validation = useMemo(() => validateRules(draftRules), [draftRules]);
  const validationError = draftRules.length > 0 ? validation.error : null;
  const hasChanges = useMemo(
    () =>
      config !== null &&
      JSON.stringify(rulesToDraft(config.rules)) !== JSON.stringify(draftRules),
    [config, draftRules],
  );

  useEffect(() => {
    if (!config) return;
    setTabDirty("listeningLevels", hasChanges);
    if (hasChanges) {
      setTabState<ListeningLevelsTabState>("listeningLevels", {
        baseVersion: config.version,
        draftRules,
      });
    } else {
      clearTabState("listeningLevels");
    }
  }, [clearTabState, config, draftRules, hasChanges, setTabDirty, setTabState]);

  const updateRule = (index: number, patch: Partial<DraftRule>) => {
    setDraftRules((current) =>
      current.map((rule, ruleIndex) => (ruleIndex === index ? { ...rule, ...patch } : rule)),
    );
  };

  const updateMinute = (index: number, field: "minMinutes" | "maxMinutes", value: string) => {
    updateRule(index, { [field]: value });
  };

  const toggleUnlimited = (index: number, unlimited: boolean) => {
    const rule = draftRules[index];
    if (!rule) return;
    updateRule(index, { maxMinutes: unlimited ? null : rule.minMinutes });
  };

  const addRule = () => {
    const last = draftRules[draftRules.length - 1];
    if (!last) {
      setDraftRules([{ level: 1, minMinutes: "0", maxMinutes: null }]);
      return;
    }
    const minMinutes = readMinute(last.minMinutes);
    const maxMinutes = last.maxMinutes === null ? minMinutes : readMinute(last.maxMinutes);
    if (minMinutes === null || maxMinutes === null || maxMinutes < minMinutes) {
      setError("请先填写当前最高等级有效的起始和结束分钟，再添加等级。");
      return;
    }
    setError(null);
    setDraftRules((current) => [
      ...current.slice(0, -1),
      { ...last, maxMinutes: String(maxMinutes) },
      { level: last.level + 1, minMinutes: String(maxMinutes + 1), maxMinutes: null },
    ]);
  };

  const removeRule = (index: number) => {
    setDraftRules((current) => {
      if (current.length <= 1) return current;
      const next = reindexRules(current.filter((_, ruleIndex) => ruleIndex !== index));
      return next.map((rule, ruleIndex) =>
        ruleIndex === next.length - 1 ? { ...rule, maxMinutes: null } : rule,
      );
    });
  };

  const handleResetDraft = () => {
    if (!config) return;
    setDraftRules(rulesToDraft(config.rules));
    setError(null);
  };

  const saveRules = async () => {
    if (!config) return;
    if (validation.error || !validation.rules) {
      setError(validation.error ?? "等级区间无效");
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const saved = await saveListeningLevelConfig(config.version, validation.rules);
      setConfig(saved);
      setDraftRules(rulesToDraft(saved.rules));
      clearTabState("listeningLevels");
      setTabDirty("listeningLevels", false);
      void message.success(`听歌等级已保存（当前版本 v${saved.version}）`);
    } catch (reason) {
      if (reason instanceof ListeningLevelVersionConflictError) {
        setError("配置已被其他管理员更新，请刷新后重新编辑再保存。");
      } else {
        setError(reason instanceof Error ? reason.message : "听歌等级配置保存失败");
      }
    } finally {
      setSaving(false);
    }
  };

  const columns: ColumnsType<DraftRule> = [
    {
      title: "等级",
      key: "level",
      width: 96,
      align: "center",
      render: (_, record) => (
        <Tag color="geekblue" className="pisa-mono" style={{ marginInlineEnd: 0, fontWeight: 600 }}>
          Lv {record.level}
        </Tag>
      ),
    },
    {
      title: "起始分钟",
      key: "minMinutes",
      width: 184,
      render: (_, record, index) => (
        <InputNumber
          min={0}
          step={1}
          precision={0}
          value={readMinute(record.minMinutes)}
          disabled={saving || index === 0}
          onChange={(val) => updateMinute(index, "minMinutes", val !== null ? String(val) : "")}
          className="w-full"
          addonAfter="分钟"
        />
      ),
    },
    {
      title: "结束分钟",
      key: "maxMinutes",
      width: 204,
      render: (_, record, index) => {
        const isUnlimited = record.maxMinutes === null;
        return (
          <InputNumber
            min={readMinute(record.minMinutes) ?? 0}
            step={1}
            precision={0}
            value={isUnlimited ? null : readMinute(record.maxMinutes ?? "")}
            placeholder={isUnlimited ? "无上限" : "请输入结束分钟"}
            disabled={saving || isUnlimited}
            onChange={(val) => updateMinute(index, "maxMinutes", val !== null ? String(val) : "")}
            className="w-full"
            addonAfter={isUnlimited ? "∞" : "分钟"}
          />
        );
      },
    },
    {
      title: "上限设置",
      key: "unlimited",
      width: 116,
      align: "center",
      render: (_, record, index) => {
        const isLast = index === draftRules.length - 1;
        const isUnlimited = record.maxMinutes === null;
        return (
          <Checkbox
            checked={isUnlimited}
            disabled={saving || !isLast}
            onChange={(e) => toggleUnlimited(index, e.target.checked)}
          >
            无上限
          </Checkbox>
        );
      },
    },
    {
      title: "区间跨度说明",
      key: "span",
      render: (_, record) => (
        <span className="pisa-mono pisa-text-secondary">
          {formatDurationSpan(record.minMinutes, record.maxMinutes)}
        </span>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 68,
      align: "right",
      render: (_, __, index) => (
        <Tooltip title={saving || draftRules.length <= 1 ? "仅剩一级不可删除" : "删除等级"}>
          <Popconfirm
            title="确认删除该等级？"
            description="删除后后续等级将自动向前重排，并将最后一级设为无上限。"
            onConfirm={() => removeRule(index)}
            disabled={saving || draftRules.length <= 1}
            okText="确定删除"
            cancelText="取消"
            okButtonProps={{ danger: true }}
          >
            <Button
              type="link"
              danger
              size="small"
              aria-label="删除等级"
              icon={<DeleteOutlined />}
              disabled={saving || draftRules.length <= 1}
            />
          </Popconfirm>
        </Tooltip>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">听歌等级</h1>
            {config ? (
              <Tag color="blue" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
                v{config.version}
              </Tag>
            ) : null}
            {hasChanges ? (
              <Tag color="warning" style={{ marginInlineEnd: 0 }}>
                有未保存修改
              </Tag>
            ) : null}
          </div>
          <p className="pisa-page-desc">
            按全设备去重后的累计听歌分钟动态计算等级：Lv 1 从 0 分钟起，相邻区间须连续不重叠且末级无上限
          </p>
        </div>

        <div className="pisa-page-actions">
          {hasChanges ? (
            <Popconfirm
              title="放弃当前未保存的修改？"
              description="将恢复为服务端最新已保存的等级区间。"
              okText="放弃修改"
              cancelText="继续编辑"
              okButtonProps={{ danger: true }}
              onConfirm={handleResetDraft}
            >
              <Button icon={<UndoOutlined />} disabled={saving}>
                放弃修改
              </Button>
            </Popconfirm>
          ) : null}
          <Button
            icon={<ReloadOutlined />}
            onClick={() => void loadConfig(false)}
            loading={loading}
            disabled={saving}
          >
            刷新
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            onClick={() => void saveRules()}
            loading={saving}
            disabled={loading || !hasChanges || Boolean(validationError)}
          >
            保存等级
          </Button>
        </div>
      </header>

      {error ? (
        <Alert
          type="error"
          showIcon
          message={error}
          closable
          onClose={() => setError(null)}
        />
      ) : null}

      {validationError ? (
        <Alert
          type="warning"
          showIcon
          message={`区间连续性校验：${validationError}`}
        />
      ) : null}

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <span className="text-sm font-medium pisa-text-primary">
                共 {draftRules.length} 个等级区间
              </span>
              {!loading && draftRules.length > 0 ? (
                validationError ? (
                  <Tag color="warning" style={{ marginInlineEnd: 0 }}>区间有误</Tag>
                ) : (
                  <Tag color="success" style={{ marginInlineEnd: 0 }}>区间连续有效</Tag>
                )
              ) : null}
            </div>

            <div className="pisa-toolbar-extra">
              <Button
                type="dashed"
                icon={<PlusOutlined />}
                onClick={addRule}
                disabled={saving || draftRules.length >= 100}
              >
                {draftRules.length >= 100 ? "已达上限 (100 级)" : "添加等级"}
              </Button>
            </div>
          </div>

          <Table<DraftRule>
            rowKey="level"
            columns={columns}
            dataSource={draftRules}
            loading={loading}
            pagination={false}
            size="middle"
            bordered
            scroll={{ x: 860 }}
          />
        </div>
      </section>
    </div>
  );
}
