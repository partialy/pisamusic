import {useOpenDetail} from "../../components/detail/detailContext";
import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { message } from "antd";
import type {
  AdminUserFilter,
  AdminUserListItem,
  AdminUserRestriction,
  AdminUserUpdatePayload,
} from "../../types/config";
import { deleteAdminUser, fetchAdminUsers, updateAdminUser, updateAdminUserRestriction } from "../../api/client";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import UserManagementTab from "../../components/tabs/UserManagementTab";
import UserEditModal from "../../components/modals/UserEditModal";
import UserRestrictionModal from "../../components/modals/UserRestrictionModal";
import BatchVipModal from "../../components/modals/BatchVipModal";
import BatchBenefitModal from "../../components/benefitGrants/BatchBenefitModal";
import DirectMessageDrawer, {
  type DirectMessageTarget,
} from "../../components/user/DirectMessageDrawer";

type UsersTabState = {
  filter: AdminUserFilter;
  offset: number;
};

export default function UserListPage() {
  const navigate = useNavigate();
  const openDetail=useOpenDetail();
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
  const [restrictionUser, setRestrictionUser] = useState<AdminUserListItem | null>(null);
  const [restrictionSaving, setRestrictionSaving] = useState(false);
  const [selectedUsers, setSelectedUsers] = useState<AdminUserListItem[]>([]);
  const [batchVipOpen, setBatchVipOpen] = useState(false);
  const [benefitTargets,setBenefitTargets]=useState<AdminUserListItem[]|null>(null);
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
      void message.success(`已删除用户 ${user.nickname?.trim() || user.username}`);
      await loadUsers();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除用户失败");
    } finally {
      setDeletingId(null);
    }
  };

  const handleRestrictionSave = async (restriction: AdminUserRestriction) => {
    if (!restrictionUser || restrictionSaving) return;
    setRestrictionSaving(true);
    try {
      const updated = await updateAdminUserRestriction(restrictionUser.id, restriction);
      setUsers((prev) => prev.map((user) => user.id === updated.id ? updated : user));
      setSelectedUsers((prev) => prev.map((user) => user.id === updated.id ? updated : user));
      void message.success(updated.accountStatus === "banned" ? "账号已封禁" : "账号已恢复正常");
      setRestrictionUser(null);
    } catch (error) {
      void message.error(error instanceof Error ? error.message : "保存账号状态失败");
    } finally {
      setRestrictionSaving(false);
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
        onView={(user) => openDetail({type:"user",id:user.id})}
        onEdit={setEditing}
        onChangeRestriction={setRestrictionUser}
        onDelete={(user) => void handleDelete(user)}
        onMessage={setMessageTarget}
        onBatchVip={() => setBatchVipOpen(true)}
        onBatchBenefit={()=>setBenefitTargets(selectedUsers)}
        onBenefit={user=>setBenefitTargets([user])}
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

      {restrictionUser && (
        <UserRestrictionModal
          user={restrictionUser}
          saving={restrictionSaving}
          onClose={() => setRestrictionUser(null)}
          onSave={(restriction) => void handleRestrictionSave(restriction)}
        />
      )}

      {benefitTargets!==null&&<BatchBenefitModal open initialSelected={benefitTargets} onClose={()=>setBenefitTargets(null)} onCreated={id=>{setBenefitTargets(null);setSelectedUsers([]);navigate('/users?tab=benefitGrants&batchId='+encodeURIComponent(id));}}/>}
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
