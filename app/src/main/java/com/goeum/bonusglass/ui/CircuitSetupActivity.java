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

public final class CircuitSetupActivity extends AppCompatActivity {
    private View selectStep;
    private View materialsStep;
    private View readyStep;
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
    private VoiceNarrator narrator;
    private Button muteButton;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_circuit_setup);
        narrator = new VoiceNarrator(this);

        stepLabel = findViewById(R.id.setupStepLabel);
        selectStep = findViewById(R.id.circuitSelectStep);
        materialsStep = findViewById(R.id.materialsStep);
        readyStep = findViewById(R.id.readyStep);
        backButton = findViewById(R.id.setupBackButton);
        nextButton = findViewById(R.id.setupNextButton);
        circuitChoices = findViewById(R.id.circuitChoices);
        materialList = findViewById(R.id.materialList);
        inputModeChoices = findViewById(R.id.inputModeChoices);
        circuitIntroduction = findViewById(R.id.circuitIntroduction);
        readySummary = findViewById(R.id.readySummary);
        muteButton = findViewById(R.id.setupMuteButton);
        Button repeatButton = findViewById(R.id.setupRepeatButton);

        populateCircuits();
        inputModeChoices.setOnCheckedChangeListener((group, checkedId) -> {
            if (step == 2 && selectedCircuit != null) updateReadySummary();
        });
        backButton.setOnClickListener(view -> moveBack());
        nextButton.setOnClickListener(view -> moveNext());
        muteButton.setOnClickListener(view -> {
            narrator.toggleMuted();
            updateMuteLabel();
        });
        repeatButton.setOnClickListener(view -> narrator.repeat());
        updateMuteLabel();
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
            option.setTextSize(17f);
            option.setPadding(12, 18, 12, 18);
            circuitChoices.addView(option);
        }
        circuitChoices.setOnCheckedChangeListener((group, checkedId) -> {
            View selected = group.findViewById(checkedId);
            selectedCircuit = selected == null ? null
                    : CircuitCatalog.find(String.valueOf(selected.getTag()));
            nextButton.setEnabled(selectedCircuit != null);
            if (selectedCircuit != null) {
                narrator.speak("circuit-" + selectedCircuit.id,
                        "You selected the " + selectedCircuit.name
                                + ". Next, let us check your materials.");
            }
        });
    }

    private void populateMaterials() {
        materialList.removeAllViews();
        materialChecks.clear();
        circuitIntroduction.setText(selectedCircuit.name + "\n\n"
                + selectedCircuit.description + "\n\nDifficulty: "
                + selectedCircuit.difficulty + "\nEstimated time: "
                + selectedCircuit.estimatedTime);
        for (String material : selectedCircuit.materials) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setText(material);
            checkBox.setTextSize(17f);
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
        stepLabel.setText("Setup " + (step + 1) + " / 3");
        backButton.setText(step == 0 ? "Home" : "Back");

        if (step == 0) {
            nextButton.setText("Next");
            nextButton.setEnabled(selectedCircuit != null);
            narrator.speak("setup-select", "Hello. Let us begin a new circuit assembly. "
                    + "Please select the circuit you would like to build.");
        } else if (step == 1) {
            nextButton.setText("Next");
            updateMaterialsReady();
            narrator.speak("setup-materials-" + selectedCircuit.id,
                    "Please check the materials shown on the screen. Select each item when it is ready.");
        } else {
            nextButton.setText("Start assembly");
            nextButton.setEnabled(true);
            updateReadySummary();
            narrator.speak("setup-ready-" + selectedCircuit.id,
                    "Everything is ready. Keep the power disconnected, place the entire breadboard "
                            + "in view, and start the assembly when you are ready.");
        }
    }

    private void updateMuteLabel() {
        muteButton.setText(narrator.isMuted() ? "Unmute" : "Mute");
    }

    @Override protected void onDestroy() {
        narrator.shutdown();
        super.onDestroy();
    }

    private void updateReadySummary() {
        int selectedModeId = inputModeChoices.getCheckedRadioButtonId();
        String mode = selectedModeId == R.id.x3ModeChoice
                ? "RayNeo X3 Pro live video" : "Demo mode";
        readySummary.setText("Selected circuit\n" + selectedCircuit.name
                + "\n\nMaterials\n" + selectedCircuit.materials.size() + " / "
                + selectedCircuit.materials.size() + " ready"
                + "\n\nInput mode\n" + mode
                + "\n\nKeep the entire board visible and begin with the power disconnected.");
    }

    private void startAssembly() {
        String mode = inputModeChoices.getCheckedRadioButtonId() == R.id.x3ModeChoice
                ? AssemblySessionConfig.MODE_X3_PRO : AssemblySessionConfig.MODE_DEMO;
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(AssemblySessionConfig.EXTRA_CIRCUIT_ID, selectedCircuit.id);
        intent.putExtra(AssemblySessionConfig.EXTRA_INPUT_MODE, mode);
        startActivity(intent);
        finish();
    }
}
