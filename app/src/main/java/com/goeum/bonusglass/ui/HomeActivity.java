package com.goeum.bonusglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

import androidx.appcompat.app.AppCompatActivity;

import com.goeum.bonusglass.MainActivity;
import com.goeum.bonusglass.R;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.session.AssemblySessionConfig;

public final class HomeActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        Button start = findViewById(R.id.startNewAssemblyButton);
        // Circuit choice and the materials checklist (CircuitSetupActivity) are skipped for now
        // to get into testing quickly: start the default circuit with the X3 Pro directly.
        start.setOnClickListener(view -> startActivity(new Intent(this, MainActivity.class)
                .putExtra(AssemblySessionConfig.EXTRA_CIRCUIT_ID,
                        CircuitCatalog.all().get(0).id)
                .putExtra(AssemblySessionConfig.EXTRA_INPUT_MODE, AssemblySessionConfig.MODE_X3_PRO)));
    }
}
