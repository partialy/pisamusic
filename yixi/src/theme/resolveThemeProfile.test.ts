import { describe, expect, it } from "vitest";
import { resolveThemeProfile } from "./resolveThemeProfile";

describe("resolveThemeProfile", () => {
  it("resolves color-light when backgroundMode is color and mode is light", () => {
    const profile = resolveThemeProfile({
      mode: "light",
      systemDark: false,
      backgroundMode: "color",
    });

    expect(profile).toEqual({
      backgroundMode: "color",
      colorScheme: "light",
      activeStyle: "color-light",
      imageTone: "dark",
      surfaceScheme: "light",
    });
  });

  it("resolves color-dark when backgroundMode is color and mode is dark", () => {
    const profile = resolveThemeProfile({
      mode: "dark",
      systemDark: false,
      backgroundMode: "color",
    });

    expect(profile).toEqual({
      backgroundMode: "color",
      colorScheme: "dark",
      activeStyle: "color-dark",
      imageTone: "dark",
      surfaceScheme: "dark",
    });
  });

  it("follows systemDark when backgroundMode is color and mode is system", () => {
    const profileDark = resolveThemeProfile({
      mode: "system",
      systemDark: true,
      backgroundMode: "color",
    });

    expect(profileDark).toEqual({
      backgroundMode: "color",
      colorScheme: "dark",
      activeStyle: "color-dark",
      imageTone: "dark",
      surfaceScheme: "dark",
    });

    const profileLight = resolveThemeProfile({
      mode: "system",
      systemDark: false,
      backgroundMode: "color",
    });

    expect(profileLight).toEqual({
      backgroundMode: "color",
      colorScheme: "light",
      activeStyle: "color-light",
      imageTone: "dark",
      surfaceScheme: "light",
    });
  });

  it("resolves image style with dark surfaceScheme when backgroundMode is image and imageIsDark is dark/light", () => {
    const profileFromLight = resolveThemeProfile({
      mode: "light",
      systemDark: false,
      backgroundMode: "image",
      imageIsDark: true,
    });

    expect(profileFromLight).toEqual({
      backgroundMode: "image",
      colorScheme: "light",
      activeStyle: "image-dark",
      imageTone: "dark",
      surfaceScheme: "dark",
    });

    const profileFromDark = resolveThemeProfile({
      mode: "dark",
      systemDark: false,
      backgroundMode: "image",
      imageIsDark: false,
    });

    expect(profileFromDark).toEqual({
      backgroundMode: "image",
      colorScheme: "dark",
      activeStyle: "image-light",
      imageTone: "light",
      surfaceScheme: "light",
    });
  });

  it("resolves refreshed-dark with dark surfaceScheme while keeping user colorScheme intact", () => {
    const profile = resolveThemeProfile({
      mode: "light",
      systemDark: false,
      backgroundMode: "refreshed",
      imageIsDark: false,
    });

    expect(profile).toEqual({
      backgroundMode: "refreshed",
      colorScheme: "light",
      activeStyle: "refreshed-dark",
      imageTone: "dark",
      surfaceScheme: "dark",
    });
  });

  it("defaults to color backgroundMode when backgroundMode is omitted or null", () => {
    const profile = resolveThemeProfile({
      mode: "light",
      systemDark: false,
      backgroundMode: null,
    });

    expect(profile.backgroundMode).toBe("color");
    expect(profile.activeStyle).toBe("color-light");
  });
});
