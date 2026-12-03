import { useEffect } from "react";
import { useLocation, useSearchParams } from "react-router-dom";

export function useAdminConfigSection(ready = true) {
  const [params] = useSearchParams();
  const { key } = useLocation();
  const section = params.get("section");

  useEffect(() => {
    if (!ready || !section) return;
    const frame = requestAnimationFrame(() => {
      document.getElementById(`admin-config-${section}`)?.scrollIntoView({ block: "start" });
    });
    return () => cancelAnimationFrame(frame);
  }, [key, ready, section]);
}
