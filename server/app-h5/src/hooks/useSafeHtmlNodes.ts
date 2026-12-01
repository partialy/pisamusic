import {createElement,Fragment,useMemo,type ReactNode} from "react";
const TAGS=new Set(["div","p","span","br","strong","b","em","i","u","s","del","small","ul","ol","li","h1","h2","h3","h4","h5","h6","blockquote","pre","code","hr","table","thead","tbody","tr","td","th","a"]);
const BLOCKED=new Set(["script","style","iframe","object","embed","template","svg","math"]);
const FAQ_BLOCKED=new Set([...BLOCKED,"form","textarea","option","noscript","img"]);
export function safeFaqUrl(s:string){try{const u=new URL(s);return /^https:\/\//i.test(s)&&u.protocol==="https:"&&!u.username&&!u.password&&!/[\x00-\x20\x7f]/.test(s);}catch{return false;}}
function render(parent:ParentNode,strict:boolean,depth=0):ReactNode[]{
  if(strict&&depth>32)return [];
  return Array.from(parent.childNodes).flatMap<ReactNode>((node,i)=>{
    if(node.nodeType===Node.TEXT_NODE)return [node.textContent];
    if(!(node instanceof HTMLElement)||(strict?FAQ_BLOCKED:BLOCKED).has(node.localName))return [];
    const tag=node.localName,children=render(node,strict,depth+1);
    if(!TAGS.has(tag))return [createElement(Fragment,{key:i},children)];
    if(tag==="br"||tag==="hr")return [createElement(tag,{key:i})];
    if(tag==="a"){const href=node.getAttribute("href")||"";return (strict?safeFaqUrl(href):/^https?:\/\//i.test(href))?[createElement("a",{key:i,href,target:"_blank",rel:"noopener noreferrer",className:"underline"},children)]:[createElement(Fragment,{key:i},children)];}
    return [createElement(tag,{key:i},children)];
  });
}
export function useSafeHtmlNodes(html:string,strictFaq=false){
  return useMemo(()=>{const tpl=document.createElement("template");tpl.innerHTML=html;return render(tpl.content,strictFaq);},[html,strictFaq]);
}
