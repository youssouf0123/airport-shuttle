package com.managetransportation.driver;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override public void onCreate(Bundle state) {
        RideAlert.prepare(this);
        registerPlugin(RideAlert.class);
        super.onCreate(state);
    }
}
