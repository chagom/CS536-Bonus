package com.goeum.bonusglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.goeum.bonusglass.MainActivity;
import com.goeum.bonusglass.R;
import com.goeum.bonusglass.partb.circuit.CircuitCatalog;
import com.goeum.bonusglass.partb.circuit.CircuitDefinition;
import com.goeum.bonusglass.partb.session.AssemblySessionConfig;

import java.util.ArrayList;
import java.util.List;

import android.content.SharedPreferences;
import android.widget.EditText;

import com.goeum.bonusglass.BuildConfig;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CircuitSetupActivity extends AppCompatActivity {
    private View selectStep;
    private View materialsStep;
    private View readyStep;
    private View connectionStep;

    private EditText setupEndpoint, setupServer, setupCode;
    private TextView glassesStatus, serverStatus, arduinoStatus;

    private final ExecutorService tester = Executors.newSingleThreadExecutor();

    private TextView stepLabel;
    private Button backButton;
    private Button nextButton;

    private RadioGroup circuitChoices;
    private LinearLayout materialList;
    private RadioGroup inputModeChoices;
    private TextView circuitIntroduction;
    private TextView readySummary;

    private final List<CheckBox> materialChecks = new ArrayList<>();
    private CircuitDefinition selectedCircuit;
    private int step;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_circuit_setup);

        stepLabel = findViewById(R.id.setupStepLabel);
        selectStep = findViewById(R.id.circuitSelectStep);
        materialsStep = findViewById(R.id.materialsStep);
        readyStep = findViewById(R.id.readyStep);
        connectionStep = findViewById(R.id.connectionStep);

        setupEndpoint = findViewById(R.id.setupEndpoint);
        setupServer = findViewById(R.id.setupServer);
        setupCode = findViewById(R.id.setupCode);

        glassesStatus = findViewById(R.id.setupGlassesStatus);
        serverStatus = findViewById(R.id.setupServerStatus);
        arduinoStatus = findViewById(R.id.setupArduinoStatus);

        SharedPreferences saved = connectionPrefs();
        setupEndpoint.setText(saved.getString("endpoint", "http://127.0.0.1:8081/h264"));
        setupServer.setText(saved.getString("assistant_server",
                BuildConfig.AGENT_SERVER_URL));
        setupCode.setText(saved.getString("assistant_code", ""));

        findViewById(R.id.setupTestButton).setOnClickListener(view -> testConnections());

        backButton = findViewById(R.id.setupBackButton);
        nextButton = findViewById(R.id.setupNextButton);
        circuitChoices = findViewById(R.id.circuitChoices);
        materialList = findViewById(R.id.materialList);
        inputModeChoices = findViewById(R.id.inputModeChoices);
        circuitIntroduction = findViewById(R.id.circuitIntroduction);
        readySummary = findViewById(R.id.readySummary);

        populateCircuits();
        inputModeChoices.setOnCheckedChangeListener((group, checkedId) -> {
            if (step == 2 && selectedCircuit != null) updateReadySummary();
        });
        backButton.setOnClickListener(view -> moveBack());
        nextButton.setOnClickListener(view -> moveNext());
        showStep(0);
    }

    private void populateCircuits() {
        for (CircuitDefinition circuit : CircuitCatalog.all()) {
            RadioButton option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setTag(circuit.id);
            option.setText(circuit.name + "\n" + circuit.difficulty + " · "
                    + circuit.estimatedTime + " · "
                    + circuit.requiredConnectionCount + " required connections");

            option.setTextSize(15f);
            option.setPadding(12, 18, 12, 18);

            circuitChoices.addView(option);
        }

        circuitChoices.setOnCheckedChangeListener((group, checkedId) -> {
            View selected = group.findViewById(checkedId);
            selectedCircuit = selected == null ? null
                    : CircuitCatalog.find(String.valueOf(selected.getTag()));
            nextButton.setEnabled(selectedCircuit != null);
        });
    }

    private void populateMaterials() {
        materialList.removeAllViews();
        materialChecks.clear();
        circuitIntroduction.setText(selectedCircuit.name + "\n\n"
                + selectedCircuit.description + "\n\nDifficulty: "
                + selectedCircuit.difficulty + "\nEstimated time: "
                + selectedCircuit.estimatedTime);

        Button all = new Button(this);
        all.setText("Select all");
        all.setOnClickListener(view -> {
            boolean check = false;

            for (CheckBox box : materialChecks) check |= !box.isChecked();

            for (CheckBox box : materialChecks) box.setChecked(check);

            all.setText(check ? "Clear all" : "Select all");
        });
        materialList.addView(all);

        for (String material : selectedCircuit.materials) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setText(material);
            checkBox.setTextSize(15f);
            checkBox.setPadding(4, 8, 4, 8);
            checkBox.setOnCheckedChangeListener((button, checked) -> updateMaterialsReady());

            materialChecks.add(checkBox);
            materialList.addView(checkBox);
        }

        updateMaterialsReady();
    }

    private void updateMaterialsReady() {
        boolean complete = !materialChecks.isEmpty();

        for (CheckBox checkBox : materialChecks) complete &= checkBox.isChecked();

        if (step == 1) nextButton.setEnabled(complete);
    }

    private void moveNext() {
        if (step == 0 && selectedCircuit != null) {
            populateMaterials();
            showStep(1);
        } else if (step == 1) {
            showStep(2);
        } else if (step == 2) {
            showStep(3);
            testConnections();
        } else if (step == 3) {
            startAssembly();
        }
    }

    private void moveBack() {
        if (step == 0) finish();
        else showStep(step - 1);
    }

    private void showStep(int nextStep) {
        step = nextStep;

        selectStep.setVisibility(step == 0 ? View.VISIBLE : View.GONE);
        materialsStep.setVisibility(step == 1 ? View.VISIBLE : View.GONE);
        readyStep.setVisibility(step == 2 ? View.VISIBLE : View.GONE);
        connectionStep.setVisibility(step == 3 ? View.VISIBLE : View.GONE);

        stepLabel.setText("Setup " + (step + 1) + " / 4");
        backButton.setText(step == 0 ? "Home" : "Back");

        if (step == 0) {
            nextButton.setText("Next");
            nextButton.setEnabled(selectedCircuit != null);
        } else if (step == 1) {
            nextButton.setText("Next");
            updateMaterialsReady();
        } else if (step == 2) {
            nextButton.setText("Next");
            nextButton.setEnabled(true);
            updateReadySummary();
        } else {
            nextButton.setText("Start assembly");
            nextButton.setEnabled(true);
            findViewById(R.id.setupGlassesGroup).setVisibility(
                    liveMode() ? View.VISIBLE : View.GONE);
        }
    }

    private void updateReadySummary() {
        int selectedModeId = inputModeChoices.getCheckedRadioButtonId();
        String mode = selectedModeId == R.id.x3ModeChoice
                ? "RayNeo X3 Pro live video" : "Demo mode";

        readySummary.setText("Selected circuit\n" + selectedCircuit.name
                + "\n\nMaterials\n" + selectedCircuit.materials.size() + " / "
                + selectedCircuit.materials.size() + " ready\n\nInput mode\n" + mode
                + "\n\nNext, check the connections. Keep the entire board visible and begin with "
                + "the power disconnected.");
    }

    private boolean liveMode() {
        return inputModeChoices.getCheckedRadioButtonId() == R.id.x3ModeChoice;
    }

    /** The main screen reads its addresses from the same place. */
    private SharedPreferences connectionPrefs() {
        return getSharedPreferences("MainActivity", MODE_PRIVATE);
    }

    /** Tries each link in the background and marks it ✓ or ✕. */
    private void testConnections() {
        String video = setupEndpoint.getText().toString().trim();
        String server = setupServer.getText().toString().trim().replaceAll("/+$", "");
        String code = setupCode.getText().toString().trim();
        boolean live = liveMode();

        glassesStatus.setText("Glasses video · testing…");
        serverStatus.setText("AI server · testing…");
        arduinoStatus.setText("Arduino · testing…");
        tester.execute(() -> {
            String glasses =
                    live ? ConnectionCheck.video(video) : "Glasses video · skipped in demo mode";
            String ai = ConnectionCheck.server(server, code);
            String arduino = ConnectionCheck.arduino(server, code);
            runOnUiThread(() -> {
                glassesStatus.setText(glasses);
                serverStatus.setText(ai);
                arduinoStatus.setText(arduino);
            });
        });
    }

    @Override
    protected void onDestroy() {
        tester.shutdownNow();
        super.onDestroy();
    }

    private void startAssembly() {
        connectionPrefs().edit()
                .putString("endpoint", setupEndpoint.getText().toString().trim())
                .putString("assistant_server", setupServer.getText().toString().trim())
                .putString("assistant_code", setupCode.getText().toString().trim())
                .apply();
        String mode = inputModeChoices.getCheckedRadioButtonId() == R.id.x3ModeChoice
                ? AssemblySessionConfig.MODE_X3_PRO : AssemblySessionConfig.MODE_DEMO;
        Intent intent = new Intent(this, MainActivity.class);

        intent.putExtra(AssemblySessionConfig.EXTRA_CIRCUIT_ID, selectedCircuit.id);
        intent.putExtra(AssemblySessionConfig.EXTRA_INPUT_MODE, mode);

        Bundle study = getIntent().getExtras();

        for (String key : new String[]{AssemblySessionConfig.EXTRA_CONDITION,
                AssemblySessionConfig.EXTRA_AI_BOX, AssemblySessionConfig.EXTRA_AI_EVENTS}) {
            Object value = study == null ? null : study.get(key);

            if (value != null) intent.putExtra(key, String.valueOf(value));
        }

        startActivity(intent);
        finish();
    }
}
