-- Keyboard themes that cost one rewarded ad per change: the six gradient themes added after the V38 catalogue
-- (twilight, crimson_night, espresso, golden_hour, arctic, meadow) and `custom`, the user's own design.
--
-- The app bundles the six gradients and applies a change to any of these seven only after a verified rewarded-ad
-- session, and the reward-session endpoint refuses a theme that is not access_type REWARDED_AD with an enabled
-- theme_reward_configs row. Without these rows the app could not even ask for a reward. `custom` is a reward target
-- only: the app never draws it from the catalogue (its colors are the user's, stored on the device); the manifest here
-- is the default design the editor starts from, so the row is a valid theme like any other.
--
-- Like everything in V38, the reward side ships OFF: each config row is disabled and has no ad unit. Turning a theme's
-- ad on (a real ad unit profile and enabled = TRUE) is operator configuration in the admin console. Until then the
-- themes are listed with access REWARD_REQUIRED and reward.enabled = false, and the app says that no ad is available.
--
-- Manifests are in V38's remote visual-token format (schemaVersion 1) with the values of the app's ThemeCatalog
-- entries (and CustomTheme.DEFAULT_SPEC for `custom`); BackendThemeSeedTest in the app holds the two in step.

INSERT INTO themes (theme_key, display_name, description, manifest, display_order, access_type, publication_status, published_at)
VALUES
    ('twilight', 'Twilight', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF171236","bgBottom":"FF2E1B52","key":"FF2E2656","special":"FF231C44","pressed":"FF453A75","accent":"FFA78BFA","onAccent":"FF000000","accentText":"FFC4B0FC","keyText":"FFEDEAFF","specialText":"FFEDEAFF","hintText":"FFAAA2D6","border":"00000000","borderWidthDp":0,"shadow":"550A0620","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FF171236","stripText":"FFEDEAFF","stripDivider":"FF231C44","warn":"FFFFB74D","popupBg":"FF2E2656","popupText":"FFEDEAFF","popupBorder":"FF453A75"}}'::jsonb, 41, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('crimson_night', 'Crimson Night', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF2A0E16","bgBottom":"FF4A1420","key":"FF4A1E2A","special":"FF381420","pressed":"FF6B2F3D","accent":"FFFF6B5E","onAccent":"FF000000","accentText":"FFFF9A8A","keyText":"FFFCEBE9","specialText":"FFFCEBE9","hintText":"FFD9A8A6","border":"00000000","borderWidthDp":0,"shadow":"5512040A","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF2A0E16","stripText":"FFFCEBE9","stripDivider":"FF381420","warn":"FFFFB74D","popupBg":"FF4A1E2A","popupText":"FFFCEBE9","popupBorder":"FF6B2F3D"}}'::jsonb, 42, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('espresso', 'Espresso', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF1D130E","bgBottom":"FF2E1D14","key":"FF36251B","special":"FF2A1C14","pressed":"FF523A2B","accent":"FFE8A75C","onAccent":"FF000000","accentText":"FFF0C28E","keyText":"FFF5EBE0","specialText":"FFF5EBE0","hintText":"FFC4AE97","border":"00000000","borderWidthDp":0,"shadow":"550C0604","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF1D130E","stripText":"FFF5EBE0","stripDivider":"FF2A1C14","warn":"FFFFB74D","popupBg":"FF36251B","popupText":"FFF5EBE0","popupBorder":"FF523A2B"}}'::jsonb, 43, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('golden_hour', 'Golden Hour', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFFE3C2","bgBottom":"FFFFF4DE","key":"FFFFFFFF","special":"FFF6D3AC","pressed":"FFEBBD8A","accent":"FFB2500A","onAccent":"FFFFFFFF","accentText":"FFA84A08","keyText":"FF40220A","specialText":"FF40220A","hintText":"FF7A5636","border":"00000000","borderWidthDp":0,"shadow":"558A5A1E","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FFFFE3C2","stripText":"FF40220A","stripDivider":"FFF6D3AC","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF40220A","popupBorder":"FFEBBD8A"}}'::jsonb, 44, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('arctic', 'Arctic', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFD9EDF8","bgBottom":"FFF0FAFD","key":"FFFFFFFF","special":"FFBFE0F1","pressed":"FF9CCEE8","accent":"FF0A6C8C","onAccent":"FFFFFFFF","accentText":"FF08627E","keyText":"FF0E2C3A","specialText":"FF0E2C3A","hintText":"FF40667A","border":"00000000","borderWidthDp":0,"shadow":"552A5A74","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FFD9EDF8","stripText":"FF0E2C3A","stripDivider":"FFBFE0F1","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF0E2C3A","popupBorder":"FF9CCEE8"}}'::jsonb, 45, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('meadow', 'Meadow', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFE4F2D8","bgBottom":"FFF4FAE8","key":"FFFFFFFF","special":"FFCEE7BC","pressed":"FFAED494","accent":"FF3E6B1E","onAccent":"FFFFFFFF","accentText":"FF3A641C","keyText":"FF1E300E","specialText":"FF1E300E","hintText":"FF50663C","border":"00000000","borderWidthDp":0,"shadow":"554A6B2E","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FFE4F2D8","stripText":"FF1E300E","stripDivider":"FFCEE7BC","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF1E300E","popupBorder":"FFAED494"}}'::jsonb, 46, 'REWARDED_AD', 'PUBLISHED', NOW()),
    ('custom', 'Custom', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF1A2B4A","bgBottom":"FF0F1A2E","key":"FF2E4468","special":"FF263855","pressed":"FF5C6D89","accent":"FFFFB300","onAccent":"FF000000","accentText":"FFFFB300","keyText":"FFFFFFFF","specialText":"FFFFFFFF","hintText":"FFC0C7D2","border":"00000000","borderWidthDp":0,"shadow":"55000000","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF1A2B4A","stripText":"FFFFFFFF","stripDivider":"FF5F6B80","warn":"FFFFB74D","popupBg":"FF2E4468","popupText":"FFFFFFFF","popupBorder":"FF5C6D89"}}'::jsonb, 47, 'REWARDED_AD', 'PUBLISHED', NOW())
ON CONFLICT (theme_key) DO NOTHING;

INSERT INTO theme_reward_configs
    (theme_id, enabled, ad_unit_profile_id, reward_duration_type, duration_seconds, repeat_activation, daily_limit, cooldown_seconds)
SELECT id, FALSE, NULL::uuid, 'TEMPORARY', 86400, TRUE, 3, 0
FROM themes
WHERE access_type = 'REWARDED_AD'
  AND theme_key IN (
        'twilight',
        'crimson_night',
        'espresso',
        'golden_hour',
        'arctic',
        'meadow',
        'custom')
ON CONFLICT (theme_id) DO NOTHING;
