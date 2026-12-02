import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { message } from "antd";
import type {
  AdminUserFilter,
  AdminUserListItem,
  AdminUserUpdatePayload,
} from "../types/config";
import { deleteAdminUser, fetchAdminUsers, updateAdminUser } from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import UserManagementTab from "../components/tabs/UserManagementTab";
import UserEditModal from "../components/modals/UserEditModal";
import BatchVipModal from "../components/modals/BatchVipModal";
import DirectMessageDrawer, {
  type DirectMessageTarget,
} from "../components/user/DirectMessageDrawer";

type UsersTabState = {
  filter: AdminUserFilter;
  offset: number;
};

export default function UserManagementPage() {
  const navigate = useNavigate();
  const { themeColor, registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<UsersTabState>("users");

  const [users, setUsers] = useState<AdminUserListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState<number>(() => savedState?.offset ?? 0);
  const [limit] = useState(20);
  const [filter, setFilter] = useState<AdminUserFilter>(() => savedState?.filter ?? {});
  const [loading, setLoading] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [editing, setEditing] = useState<AdminUserListItem | null>(null);
  const [saving, setSaving] = useState(false);
  const [selectedUsers, setSelectedUsers] = useState<AdminUserListItem[]>([]);
  const [batchVipOpen, setBatchVipOpen] = useState(false);
  const [messageTarget, setMessageTarget] = useState<DirectMessageTarget | null>(null);

  useEffect(() => {
    setTabState<UsersTabState>("users", { filter, offset });
  }, [filter, offset, setTabState]);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const result = await fetchAdminUsers({ ...filter, offset, limit });
      setUsers(result.list);
      setTotal(result.total);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "加载用户列表失败");
    } finally {
      setLoading(false);
    }
  }, [filter, offset, limit]);

  useEffect(() => {
    registerPageActions({ refresh: loadUsers });
    return () => registerPageActions(null);
  }, [loadUsers, registerPageActions]);

  useEffect(() => {
    void loadUsers();
  }, [loadUsers]);

  const handleFilterChange = (next: AdminUserFilter) => {
    setFilter(next);
    setOffset(0);
  };

  const handleSave = async (payload: AdminUserUpdatePayload) => {
    if (!editing) return;
    setSaving(true);
    try {
      const updated = await updateAdminUser(editing.id, payload);
      setUsers((prev) => prev.map((user) => (user.id === updated.id ? updated : user)));
      setSelectedUsers((prev) => prev.map((user) => (user.id === updated.id ? updated : user)));
      void message.success("用户资料已保存");
      setEditing(null);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "保存用户资料失败");
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async (user: AdminUserListItem) => {
    setDeletingId(user.id);
    try {
      await deleteAdminUser(user.id);
      setSelectedUsers((prev) => prev.filter((item) => item.id !== user.id));
      void message.success(`已删除用户 ${user.username}`);
      await loadUsers();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除用户失败");
    } finally {
      setDeletingId(null);
    }
  };

  return (
    <>
      <UserManagementTab
        users={users}
        total={total}
        offset={offset}
        limit={limit}
        filter={filter}
        loading={loading}
        deletingId={deletingId}
        selectedUsers={selectedUsers}
        themeColor={themeColor}
        onSelectionChange={setSelectedUsers}
        onFilterChange={handleFilterChange}
        onPageChange={setOffset}
        onRefresh={() => void loadUsers()}
        onView={(user) => navigate(`/user-assets?userId=${encodeURIComponent(user.id)}`)}
        onEdit={setEditing}
        onDelete={(user) => void handleDelete(user)}
        onMessage={setMessageTarget}
        onBatchVip={() => setBatchVipOpen(true)}
      />

      {editing ? (
        <UserEditModal
          user={editing}
          themeColor={themeColor}
          saving={saving}
          onClose={() => setEditing(null)}
          onSave={(payload) => void handleSave(payload)}
        />
      ) : null}

      <BatchVipModal
        open={batchVipOpen}
        initialSelected={selectedUsers}
        onClose={() => setBatchVipOpen(false)}
        onSuccess={() => {
          setSelectedUsers([]);
          void loadUsers();
        }}
      />

      <DirectMessageDrawer
        target={messageTarget}
        onClose={() => setMessageTarget(null)}
      />
    </>
  );
}
