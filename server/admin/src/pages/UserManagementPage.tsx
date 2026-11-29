import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import type {
  AdminUserFilter,
  AdminUserListItem,
  AdminUserUpdatePayload,
} from "../types/config";
import { deleteAdminUser, fetchAdminUsers, updateAdminUser } from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import UserManagementTab from "../components/tabs/UserManagementTab";
import UserEditModal from "../components/modals/UserEditModal";

export default function UserManagementPage() {
  const navigate = useNavigate();
  const { themeColor } = useAdminLayout();

  const [users, setUsers] = useState<AdminUserListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState(0);
  const [limit] = useState(20);
  const [filter, setFilter] = useState<AdminUserFilter>({});
  const [loading, setLoading] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [editing, setEditing] = useState<AdminUserListItem | null>(null);
  const [saving, setSaving] = useState(false);

  const loadUsers = useCallback(async () => {
    setLoading(true);
    try {
      const result = await fetchAdminUsers({ ...filter, offset, limit });
      setUsers(result.list);
      setTotal(result.total);
    } catch (e) {
      alert(e instanceof Error ? e.message : "加载用户列表失败");
    } finally {
      setLoading(false);
    }
  }, [filter, offset, limit]);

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
      setEditing(null);
    } catch (e) {
      alert(e instanceof Error ? e.message : "保存用户资料失败");
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async (user: AdminUserListItem) => {
    if (
      !window.confirm(
        `确定要删除用户 ${user.username} 吗？该账号的收藏和歌单同步数据也会被级联删除。`,
      )
    )
      return;
    setDeletingId(user.id);
    try {
      await deleteAdminUser(user.id);
      await loadUsers();
    } catch (e) {
      alert(e instanceof Error ? e.message : "删除用户失败");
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
        themeColor={themeColor}
        onFilterChange={handleFilterChange}
        onPageChange={setOffset}
        onRefresh={() => void loadUsers()}
        onView={(user) => navigate(`/user-assets?userId=${encodeURIComponent(user.id)}`)}
        onEdit={setEditing}
        onDelete={(user) => void handleDelete(user)}
        onMessage={(target) =>
          navigate(`/messages?userId=${encodeURIComponent(target.id)}`)
        }
        onBatchVip={() => navigate("/vip-operations")}
      />

      {editing && (
        <UserEditModal
          user={editing}
          themeColor={themeColor}
          saving={saving}
          onClose={() => setEditing(null)}
          onSave={(payload) => void handleSave(payload)}
        />
      )}
    </>
  );
}
