import { useEffect } from "react";
import { type FormInstance } from "antd";

export function usePolicyForm<T extends object>(form: FormInstance<T>, draft: T | undefined) {
  useEffect(() => {
    if (!draft) return;
    if (Object.entries(draft).some(([name, value]) => !Object.is(form.getFieldValue(name as Parameters<typeof form.getFieldValue>[0]), value))) {
      form.setFieldsValue(draft as Parameters<typeof form.setFieldsValue>[0]);
    }
  }, [draft, form]);
}
