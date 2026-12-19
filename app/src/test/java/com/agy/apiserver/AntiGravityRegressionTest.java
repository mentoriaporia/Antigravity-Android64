package com.agy.apiserver;

import android.content.Context;

import com.agy.oauth.OAuthConstants;
import com.agy.provider.AgyDocumentsProvider;
import com.agy.runtime.CoreInstaller;
import com.agy.runtime.RuntimeConfig;
import com.agy.runtime.RuntimeManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests confirming original AntiGravity components remain intact
 * alongside the multi-provider APIServer extension.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
public class AntiGravityRegressionTest {

    @Test
    public void originalAntiGravityConstantsAndRuntimeConfigPreserved() {
        assertEquals("2.42.0", RuntimeConfig.CORE_VERSION);
        assertEquals(45157, RuntimeConfig.DEFAULT_HTTPS_PORT);
        assertEquals("antigravity", OAuthConstants.CALLBACK_SCHEME);
        assertNotNull(OAuthConstants.TOKEN_DIR);
    }

    @Test
    public void coreInstallerDetectsAbsentVendorBinaryCleanlyWithoutCrash() {
        Context ctx = RuntimeEnvironment.getApplication();
        RuntimeManager rm = new RuntimeManager(ctx);
        assertFalse("Vendor language_server ELF is absent in open-source build", CoreInstaller.hasCoreBinary(rm));
    }

    @Test
    public void documentsProviderBlocksApiServerVaultAndConfigFromExternalExposure() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        AgyDocumentsProvider provider = new AgyDocumentsProvider();
        java.lang.reflect.Field baseDirField = AgyDocumentsProvider.class.getDeclaredField("baseDir");
        baseDirField.setAccessible(true);
        baseDirField.set(provider, ctx.getFilesDir());

        Method isExposed = AgyDocumentsProvider.class.getDeclaredMethod("isExposed", File.class);
        isExposed.setAccessible(true);

        File safeProject = new File(ctx.getFilesDir(), "projects/readme.md");
        File blockedConfig = new File(ctx.getFilesDir(), ".agy_apiserver/apiserver_config.json");
        File blockedVault = new File(ctx.getFilesDir(), ".agy_apiserver_vault/apiserver_vault.json");
        File blockedToken = new File(ctx.getFilesDir(), "credentials.json");

        assertTrue((Boolean) isExposed.invoke(provider, safeProject));
        assertFalse("APIServer config directory must be blocked from SAF", (Boolean) isExposed.invoke(provider, blockedConfig));
        assertFalse("APIServer vault must be blocked from SAF", (Boolean) isExposed.invoke(provider, blockedVault));
        assertFalse("Existing AntiGravity credential blocklist must remain intact", (Boolean) isExposed.invoke(provider, blockedToken));
    }
}
