package io.github.chromix;


import io.github.chromix.ui.AboutPage;
import android.app.Activity;
import android.os.Bundle;

/** Full-width secondary Open-Source Licenses screen with in-place expandable license texts. */
public final class LicensesActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(AboutPage.buildLicensesScreen(this));
    }
}
