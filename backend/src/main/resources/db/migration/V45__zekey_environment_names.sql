-- Server settings are set through ZEKEY_... environment variables; QAL_... was the project's first name and the server now
-- refuses to start while one is set (platform.config.ZekeyEnvironmentNames). Earlier migrations stored the old names in
-- rows operators read: which variable holds a provider's key or model (V19), the model's display name (V19) and the
-- secret references of the ArifPay accounts (V25). Nothing reads them to find a secret; this only brings the labels in
-- line. Rows an operator changed to something else are left alone.

UPDATE ai_providers
   SET configuration = replace(configuration::TEXT, '"QAL_', '"ZEKEY_')::JSONB
 WHERE position('"QAL_' IN configuration::TEXT) > 0;

UPDATE ai_models
   SET display_name = replace(display_name, 'QAL_', 'ZEKEY_')
 WHERE position('QAL_' IN display_name) > 0;

UPDATE payment_provider_accounts
   SET credential_secret_reference = 'env:ZEKEY_' || substr(credential_secret_reference, length('env:QAL_') + 1)
 WHERE credential_secret_reference LIKE 'env:QAL\_%';

UPDATE payment_provider_accounts
   SET webhook_secret_reference = 'env:ZEKEY_' || substr(webhook_secret_reference, length('env:QAL_') + 1)
 WHERE webhook_secret_reference LIKE 'env:QAL\_%';
