package io.github.chromix;


import io.github.chromix.ui.AboutPage;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Full-width secondary About screen in the chromix app. */
public final class AboutActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(AboutPage.buildAboutScreen(this,
                () -> startActivity(new Intent(this, LicensesActivity.class))));
    }
}
