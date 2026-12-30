export default {
  appId: "cn.partialy.pmdesk",
  productName: "PisaMusic",
  icon: "public/pisamusic_icon_1024.png",
  directories: {
    output: "app",
    app: "."
  },
  files: ["out/**/*","package.json","public/**/*","native/dist/*.node"],
  asarUnpack: ["node_modules/sharp/**/*", "node_modules/@img/**/*", "native/dist/*.node"],
  protocols: [
    {
      name: "PisaMusic 一起听邀请",
      schemes: ["pisamusic"],
    },
  ],
  extraResources: [
    {
      from: "data",
      to: "../data",
      filter: ["**/*"],
    },
  ],
  win: {
    // 直接使用预生成的 ICO；PNG 源带异常元数据时转换出的图标资源 Windows 无法加载
    icon: "public/icon.ico",
    target: ["nsis"],
    artifactName: "${productName} Setup ${version}.${ext}",
  },
  mac: {
    category: "public.app-category.music",
  },
  nsis: {
    oneClick: false,
    perMachine: false,
    allowToChangeInstallationDirectory: true,
  },
  publish: [
    {
      provider: "generic",
      url: "https://pm.hs.partialy.cn/api/config/desktop-updates/win32/x64",
    },
  ],
};
