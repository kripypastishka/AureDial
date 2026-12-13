package dev.auredial.testvoice;

import android.app.Activity;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.widget.TextView;

/** Receives editor intents on emulator images that ship without a contacts editor. */
public final class ContactIntentActivity extends Activity {
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        String action = getIntent().getAction();
        String number = getIntent().getStringExtra(ContactsContract.Intents.Insert.PHONE);
        TextView label = new TextView(this);
        label.setText(action.substring(action.lastIndexOf('.') + 1) + " " + number);
        setContentView(label);
    }
}
