import { useCallback, useEffect } from "react";
import { Modal, message } from "antd";
import { Link } from "react-router-dom";
import type { DynamicConfigItem } from "../types/config";
import {
  createDynamicConfig,
  deleteDynamicConfig,
  fetchDynamicConfigs,
  updateDynamicConfig,
} from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import DynamicConfigTab from "../components/tabs/DynamicConfigTab";
import DynamicConfigModal from "../components/modals/DynamicConfigModal";
import { readArrayFormValues, type ArrayFormValues } from "../components/modals/DynamicConfigArrayFields";
import { FEEDBACK_FORM_CONFIG_ID, type DynamicConfigPreset } from "../constants/dynamicConfig";

type Edit = {
  startingItem: DynamicConfigItem;
  item: DynamicConfigItem;
  startingArrayValues: ArrayFormValues;
  arrayValues: ArrayFormValues;
  isNew: boolean;
};

type State = {
  items?: DynamicConfigItem[];
  edit?: Edit;
  loading: boolean;
  saving: boolean;
  deleting?: string;
  error?: string;
  editError?: string;
};

const route = "dynamicConfig";
const newItem: DynamicConfigItem = { id: "", type: "string", content: "", createdAt: 0, updatedAt: 0 };

function isDirty(edit?: Edit) {
  if (!edit) return false;
  return JSON.stringify(edit.item) !== JSON.stringify(edit.startingItem)
    || JSON.stringify(edit.arrayValues) !== JSON.stringify(edit.startingArrayValues);
}

export default function DynamicConfigPage() {
  const [modal, modalHolder] = Modal.useModal();
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<State>(route, { loading: false, saving: false });
  const { items, edit, error, editError, loading, saving, deleting } = snapshot;
  const busy = loading || saving || deleting !== undefined;
  useAdminConfigSection(items !== undefined);

  const setEdit = useCallback((edit?: Edit) => {
    if (update({ edit, editError: undefined })) setTabDirty(route, isDirty(edit));
  }, [setTabDirty, update]);

  const load = useCallback(async () => {
    const state = read();
    if (state.loading || state.saving || state.deleting) return;
    update({ loading: true, error: undefined });
    try {
      const items = await fetchDynamicConfigs();
      update({ items: items.filter(({ id }) => id !== FEEDBACK_FORM_CONFIG_ID) });
      setEdit();
    } catch (error) {
      update({ error: error instanceof Error ? error.message : "读取动态配置失败" });
    } finally {
      update({ loading: false });
    }
  }, [read, setEdit, update]);

  useEffect(() => {
    if (!read().edit) void load();
    registerPageActions({ refresh: load });
    return () => registerPageActions(null);
  }, [load, read, registerPageActions]);

  function startEdit(item: DynamicConfigItem, isNew: boolean) {
    if (busy || !items || read().edit) return;
    const arrayValues = readArrayFormValues(item);
    setEdit({ item, startingItem: item, isNew, arrayValues, startingArrayValues: arrayValues });
  }

  function startNew(preset?: DynamicConfigPreset) {
    startEdit(preset ? { ...newItem, id: preset.id, type: preset.type, content: preset.content } : newItem, true);
  }

  function closeEditor() {
    if (read().saving) return;
    if (!isDirty(read().edit)) {
      setEdit();
      return;
    }
    modal.confirm({
      title: "放弃未保存的修改？",
      okText: "放弃修改",
      cancelText: "继续编辑",
      onOk: () => setEdit(),
    });
  }

  async function save(item: DynamicConfigItem) {
    const current = read();
    if (!current.edit || current.loading || current.saving || current.deleting) return;
    const payload = { id: item.id.trim(), type: item.type, content: item.content };
    if (payload.id === FEEDBACK_FORM_CONFIG_ID) {
      update({ editError: "请在「反馈表单配置」维护此配置。" });
      return;
    }
    update({ saving: true, editError: undefined });
    try {
      const saved = current.edit.isNew
        ? await createDynamicConfig(payload)
        : await updateDynamicConfig(current.edit.startingItem.id, payload);
      update({ items: [saved, ...(read().items ?? []).filter(({ id }) => id !== saved.id)] });
      setEdit();
      void message.success("动态配置已保存");
    } catch (error) {
      update({ editError: error instanceof Error ? error.message : "保存动态配置失败" });
    } finally {
      update({ saving: false });
    }
  }

  async function remove(item: DynamicConfigItem) {
    const current = read();
    if (current.loading || current.saving || current.deleting || current.edit) return;
    update({ deleting: item.id, error: undefined });
    try {
      await deleteDynamicConfig(item.id);
      update({ items: (read().items ?? []).filter(({ id }) => id !== item.id) });
      void message.success("动态配置已删除");
    } catch (error) {
      update({ error: error instanceof Error ? error.message : "删除动态配置失败" });
    } finally {
      update({ deleting: undefined });
    }
  }

  return (
    <>
      {modalHolder}
      <DynamicConfigTab items={items ?? []} loading={loading} ready={items !== undefined} busy={busy}
        error={error} refresh={refreshCurrentPage} onCreate={startNew}
        onEdit={(item) => startEdit(item, false)} onDelete={remove}
        links={<Link to="/system/feedback-form">反馈表单配置</Link>} />
      {edit && (
        <DynamicConfigModal editing={edit.item} isNew={edit.isNew} saving={saving} error={editError}
          arrayValues={edit.arrayValues} onArrayValuesChange={(arrayValues) => setEdit({ ...edit, arrayValues })}
          onClose={closeEditor} onChange={(item) => setEdit({ ...edit, item })} onSave={(item) => void save(item)} />
      )}
    </>
  );
}
