-- Classic Light and Classic Dark take the redesign palette (ADR 0053, docs/specs/design-tokens-2026-12.md): violet accent,
-- a solid key shadow and 8 dp corners in place of V38's green, shadowless 6 dp keys. A synced manifest overrides the theme
-- the app bundles, so without this the phones that synced would keep the old green classics.
--
-- The values are those of the app's ThemeCatalog entries; BackendThemeSeedTest holds the two in step (it applies these
-- UPDATEs over the V38 inserts). A row an administrator has edited (updated_by_user_id set) keeps its design.

UPDATE themes SET manifest = '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFECEDF2","bgBottom":"FFECEDF2","key":"FFFFFFFF","special":"FFD3D5DF","pressed":"FFD3D5DF","accent":"FF6B3FE6","onAccent":"FFFFFFFF","accentText":"FF6B3FE6","keyText":"FF1A1A20","specialText":"FF1A1A20","hintText":"FF6E7080","border":"00000000","borderWidthDp":0,"shadow":"FFB9BBC8","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFECEDF2","stripText":"FF1A1A20","stripDivider":"FFD4D6E0","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF1A1A20","popupBorder":"FFD4D6E0"}}'::jsonb,
       manifest_version = manifest_version + 1, updated_at = NOW()
 WHERE theme_key = 'classic_light' AND updated_by_user_id IS NULL;

UPDATE themes SET manifest = '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF121216","bgBottom":"FF121216","key":"FF2C2D37","special":"FF3E3F4B","pressed":"FF5B5D6D","accent":"FF7F56F5","onAccent":"FFFFFFFF","accentText":"FFB9A2FF","keyText":"FFF4F4F8","specialText":"FFF4F4F8","hintText":"FFB8BAC8","border":"00000000","borderWidthDp":0,"shadow":"FF08080A","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF121216","stripText":"FFF4F4F8","stripDivider":"FF3B3C48","warn":"FFFFB74D","popupBg":"FF3B3C48","popupText":"FFF4F4F8","popupBorder":"FF5B5D6D"}}'::jsonb,
       manifest_version = manifest_version + 1, updated_at = NOW()
 WHERE theme_key = 'classic_dark' AND updated_by_user_id IS NULL;
