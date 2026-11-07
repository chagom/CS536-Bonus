package com.goeum.bonusglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

import androidx.appcompat.app.AppCompatActivity;

import com.goeum.bonusglass.R;

public final class HomeActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        Button start = findViewById(R.id.startNewAssemblyButton);
        start.setOnClickListener(view ->
                startActivity(new Intent(this, CircuitSetupActivity.class)));
    }
}
