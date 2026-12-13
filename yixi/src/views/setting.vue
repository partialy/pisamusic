<template>
  <div class="settings-center">
    <aside class="settings-nav" aria-label="设置分类">
      <h2>设置</h2>
      <n-input v-model:value="search" placeholder="搜索设置" clearable aria-label="搜索设置" />
      <div v-if="search.trim()" class="search-results">
        <button v-for="item in results" :key="item.id" type="button" @click="locate(item)">
          {{ item.title }}<small>{{ groupTitle(item.group) }}{{ item.scene === 'desktop' ? ' · 桌面歌词' : item.scene === 'playerbar' ? ' · 底栏歌词' : '' }}</small>
        </button>
        <p v-if="!results.length">未找到匹配的设置</p>
      </div>
      <nav v-else>
        <button v-for="item in SETTING_GROUPS" :key="item.id" type="button" :class="{active:active === item.id}" :aria-current="active === item.id ? 'page' : undefined" @click="selectGroup(item.id)">{{ item.title }}</button>
      </nav>
    </aside>
    <main ref="scroll" class="settings-body">
      <h2>{{ groupTitle(active) }}</h2>
      <div v-if="active === 'account'" class="settings-stack">
        <div data-setting-id="account-sync"><SyncSetting /></div>
        <SettingSection data-setting-id="third-party" title="三方账号"><AllAccount /></SettingSection>
      </div>
      <div v-else-if="active === 'playback'" class="settings-stack">
        <PlaybackSettings /><BasicSetting section="playback" />
      </div>
      <SettingSection v-else-if="active === 'sound'" data-setting-id="dsp" title="DSP V2 音效" description="统一进入现有软件 DSP 音效面板。">
        <n-button @click="equalizer.openModal">打开音效设置</n-button>
      </SettingSection>
      <div v-else-if="active === 'lyric'" class="settings-stack">
        <AppSegmentedControl v-model="scene" label="歌词场景" :options="scenes" />
        <MainPlayerSettings v-if="scene === 'player'" />
        <DesktopLyricSettings v-else-if="scene === 'desktop'" />
        <PlayerBarLyricSettings v-else />
        <!-- 播放器主题挂载槽位：待主题模块接入，不显示无效操作。 -->
      </div>
      <LocalSetting v-else-if="active === 'download'" section="download" />
      <BasicSetting v-else-if="active === 'appearance'" section="appearance" />
      <div v-else-if="active === 'data'" data-setting-id="backup"><DataManagementSettings /></div>
      <div v-else-if="active === 'storage'" class="settings-stack"><div data-setting-id="storage-summary"><StorageSettings /></div><LocalSetting section="storage" /></div>
      <div v-else-if="active === 'shortcut'" data-setting-id="shortcut-bind"><ShortcutSetting /></div>
      <div v-else-if="active === 'lab'" class="settings-stack">
        <AdvanceSetting />
      </div>
      <div v-else class="settings-stack"><div data-setting-id="about"><AboutSetting /></div><div data-setting-id="announcements"><AnnouncementSetting /></div></div>
    </main>
  </div>
</template>
<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, ref, watch } from "vue";
import { NInput, NButton } from "naive-ui";
import { useRoute, useRouter } from "vue-router";
import { AboutSetting, AnnouncementSetting, AdvanceSetting, BasicSetting, LocalSetting, ShortcutSetting, SyncSetting } from "@/components/setting";
import SettingSection from "@/components/setting/SettingSection.vue";
import AllAccount from "@/components/setting/account/AllAccount.vue";
import MainPlayerSettings from "@/components/setting/lyric/MainPlayerSettings.vue";
import DesktopLyricSettings from "@/components/setting/lyric/DesktopLyricSettings.vue";
import PlayerBarLyricSettings from "@/components/setting/lyric/PlayerBarLyricSettings.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import PlaybackSettings from "@/components/setting/PlaybackSettings.vue";
import DataManagementSettings from "@/components/setting/DataManagementSettings.vue";
import StorageSettings from "@/components/setting/StorageSettings.vue";
import { useThemeStore } from "@/store/theme";
import { useEqualizerStore } from "@/store";
import { SETTING_GROUPS, SETTING_REGISTRY, resolveSettingGroup, searchSettings, type SettingGroup, type SettingEntry, type LyricScene } from "@/settings/registry";
defineOptions({name:"SettingView"});
const route=useRoute(), router=useRouter(), theme=useThemeStore(), equalizer=useEqualizerStore();
const search=ref(""), scroll=ref<HTMLElement|null>(null), active=ref(resolveSettingGroup(route.query.tab)), scene=ref<LyricScene>("player");
const scenes: {value:LyricScene;label:string}[]=[{value:"player",label:"主播放器"},{value:"desktop",label:"桌面歌词"},{value:"playerbar",label:"底栏歌词"}];
const results=computed(()=>searchSettings(search.value,theme.backgroundMode));
const groupTitle=(group:SettingGroup)=>SETTING_GROUPS.find(item=>item.id===group)?.title ?? "";
let generation=0, timer:ReturnType<typeof setTimeout>|undefined, highlighted:HTMLElement|null=null;
function clearHighlight(){if(timer)clearTimeout(timer);highlighted?.classList.remove("setting-search-pulse");highlighted=null;}
async function reveal(anchor:string){const id=++generation;clearHighlight();await nextTick();if(id!==generation||route.path!=="/setting")return;
  const target=scroll.value?.querySelector<HTMLElement>('[data-setting-id="'+anchor+'"]');
  if(!target)return; highlighted=target.closest<HTMLElement>(".setting-item,.lyric-setting-row") ?? target;
  highlighted.scrollIntoView({block:"center",behavior:"auto"});highlighted.classList.add("setting-search-pulse");timer=setTimeout(clearHighlight,1800);
}
function selectGroup(group:SettingGroup){active.value=group;search.value="";++generation;clearHighlight();void nextTick(()=>{if(scroll.value)scroll.value.scrollTop=0;});void router.replace({path:"/setting",query:{...route.query,tab:group,anchor:undefined}});}
function locate(item:SettingEntry){active.value=item.group;if(item.scene)scene.value=item.scene;search.value="";void router.replace({path:"/setting",query:{...route.query,tab:item.group,anchor:item.anchor}});void reveal(item.anchor);}
function syncRoute(){if(route.path!=="/setting")return;active.value=resolveSettingGroup(route.query.tab);
  const qScene=route.query.scene;
  if(active.value==="lyric"&&(qScene==="player"||qScene==="desktop"||qScene==="playerbar"))scene.value=qScene;
  const anchor=typeof route.query.anchor==="string"?route.query.anchor:route.query.tab==="announcements"?"announcements":"";
  const item=SETTING_REGISTRY.find(item=>item.anchor===anchor && item.group===active.value);if(item){if(item.scene)scene.value=item.scene;void reveal(item.anchor);}else{++generation;clearHighlight();void nextTick(()=>{if(scroll.value)scroll.value.scrollTop=0;});}
}
watch(()=>[route.path,route.query.tab,route.query.anchor,route.query.scene],syncRoute,{immediate:true});onActivated(syncRoute);onBeforeUnmount(()=>{++generation;clearHighlight();});
</script>
<style scoped>
.settings-center{display:flex;flex:1 1 0%;width:100%;gap:clamp(8px,2%,20px);height:100%;min-height:0;min-width:0;overflow:hidden;container:settings-center / inline-size;}
.settings-nav{width:200px;flex:0 0 200px;overflow:auto;padding:8px 0 16px;display:flex;flex-direction:column;gap:12px;}
.settings-nav h2,.settings-body h2{font-size:20px;margin:0 0 8px;color:var(--text-primary);}
nav,.search-results,.settings-stack{display:grid;gap:8px;min-width:0;}
.settings-nav button{text-align:left;display:block;width:100%;border:0;padding:10px 12px;border-radius:var(--radius-control);background:transparent;color:var(--text-primary);cursor:pointer;font:inherit;}
.settings-nav button:hover{background:var(--surface-hover);}
.settings-nav button.active{background:var(--surface-row-selected);color:var(--text-accent);font-weight:600;}
.settings-nav small{display:block;font-size:12px;color:var(--text-secondary);margin-top:4px;}
.settings-body{flex:1 1 0%;min-width:0;min-height:0;overflow:auto;padding:8px 12px 24px 2px;}
.settings-body :deep(.setting-search-pulse){outline:2px solid var(--text-accent);outline-offset:2px;border-radius:var(--radius-control);}
@container settings-center (max-width:680px){.settings-nav{width:145px;flex-basis:145px;}.settings-nav button{padding:8px;}.settings-body{padding-right:4px;}}
</style>
