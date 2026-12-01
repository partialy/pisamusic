import { useSafeHtmlNodes } from "../hooks/useSafeHtmlNodes";
export { safeFaqUrl } from "../hooks/useSafeHtmlNodes";
export default function SafeHtmlContent({html}:{html:string}){
  const content=useSafeHtmlNodes(html,true);
  return <div className="h5-faq-html">{content}</div>;
}
