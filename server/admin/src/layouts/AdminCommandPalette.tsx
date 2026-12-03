import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { Input, Modal, theme, type InputRef } from "antd";
import { RightOutlined, SearchOutlined } from "@ant-design/icons";
import { searchAdminWorkspace, type AdminSearchResult } from "../router/adminSearch";

type Props = {
  open: boolean;
  onClose: () => void;
  onSelect: (result: AdminSearchResult) => void;
};

const RESULTS_ID = "pisa-admin-search-results";

export default function AdminCommandPalette({ open, onClose, onSelect }: Props) {
  const { token } = theme.useToken();
  const input = useRef<InputRef>(null);
  const [keyword, setKeyword] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const results = searchAdminWorkspace(keyword);
  const active = results[activeIndex];

  useEffect(() => {
    if (open && active) document.getElementById(`${RESULTS_ID}-${active.key}`)?.scrollIntoView({ block: "nearest" });
  }, [active, open]);

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing) return;
    if (event.key === "Escape") {
      event.stopPropagation();
      onClose();
      return;
    }
    if (!results.length) return;
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      const step = event.key === "ArrowDown" ? 1 : -1;
      setActiveIndex((previous) => (previous + step + results.length) % results.length);
    } else if (event.key === "Enter" && active) {
      event.preventDefault();
      onSelect(active);
    }
  }

  return (
    <Modal open={open} title="快速查找" footer={null} width={560} onCancel={onClose}
      afterOpenChange={(visible) => {
        if (visible) input.current?.focus();
        else { setKeyword(""); setActiveIndex(0); }
      }}>
      <Input ref={input} prefix={<SearchOutlined />} placeholder="搜索页面或设置，支持拼音首字母"
        value={keyword} onChange={(event) => { setKeyword(event.target.value); setActiveIndex(0); }}
        onKeyDown={handleKeyDown} role="combobox" aria-label="搜索后台页面和配置" autoComplete="off"
        aria-expanded={open} aria-controls={RESULTS_ID}
        aria-activedescendant={active ? `${RESULTS_ID}-${active.key}` : undefined} />
      <div className="pisa-command-results" id={RESULTS_ID} role="listbox" aria-label="查找结果">
        {results.map((item, index) => (
          <div key={item.key} id={`${RESULTS_ID}-${item.key}`} role="option" aria-selected={index === activeIndex}
            className="pisa-command-result" onMouseDown={(event) => event.preventDefault()}
            style={index === activeIndex ? { background: token.colorFillTertiary } : undefined}
            onMouseMove={() => setActiveIndex(index)} onClick={() => onSelect(item)}>
            <span className="pisa-command-result-title">{item.title}</span>
            {item.breadcrumb && <span className="pisa-command-result-path">{item.breadcrumb}</span>}
            <RightOutlined aria-hidden="true" />
          </div>
        ))}
      </div>
      {results.length === 0 && <p className="pisa-command-hint" role="status">没有匹配的页面或配置</p>}
      <p className="pisa-command-hint">↑ ↓ 选择 · Enter 打开 · Esc 关闭</p>
    </Modal>
  );
}
