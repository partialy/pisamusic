<template><SettingRow :title="title" :description="description" :wide="wide"><slot /></SettingRow></template>
<script setup lang="ts">
import SettingRow from "../SettingRow.vue";
defineProps<{title:string;description?:string;wide?:boolean}>();
</script>
