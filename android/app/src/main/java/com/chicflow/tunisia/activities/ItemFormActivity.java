package com.chicflow.tunisia.activities;

import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.chicflow.tunisia.R;
import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.repository.PhotoRepository;
import com.chicflow.tunisia.repository.WardrobeRepository;
import com.chicflow.tunisia.utils.ClothingOptions;
import com.chicflow.tunisia.utils.PhotoFiles;
import com.chicflow.tunisia.utils.PhotoLoader;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Add a new clothing item, or edit/delete an existing one (when EXTRA_ITEM_ID is given). */
public class ItemFormActivity extends AppCompatActivity {

    public static final String EXTRA_ITEM_ID = "item_id";
    private static final String STATE_CAMERA_FILE = "camera_file";
    private static final String STATE_NEW_PHOTO = "new_photo";
    private static final String STATE_PHOTO_REMOVED = "photo_removed";

    private WardrobeRepository repo;
    private ClothingItem editing;        // null = we are adding a new item
    private String dateValue;            // yyyy-MM-dd

    private TextInputLayout tilName, tilCategory, tilColor, tilPrice;
    private TextInputEditText etName, etPrice, etDate;
    private MaterialAutoCompleteTextView actCategory, actColor;

    // ---- photo: nothing is saved before the user taps Save
    private ImageView ivPhoto;
    private MaterialButton btnRemovePhoto;
    private File cameraFile;             // where the camera app writes (cache folder)
    private File newPhoto;               // the chosen picture, already made small (cache folder); null = unchanged
    private boolean photoRemoved;        // the user removed the photo of an existing item
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<Uri> takePicture = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), taken -> {
                if (taken && cameraFile != null) processPicture(Uri.fromFile(cameraFile), true);
            });

    private final ActivityResultLauncher<PickVisualMediaRequest> pickPicture = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) processPicture(uri, false);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_item_form);

        repo = WardrobeRepository.getInstance();

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        tilName = findViewById(R.id.tilName);
        tilCategory = findViewById(R.id.tilCategory);
        tilColor = findViewById(R.id.tilColor);
        tilPrice = findViewById(R.id.tilPrice);
        etName = findViewById(R.id.etName);
        etPrice = findViewById(R.id.etPrice);
        etDate = findViewById(R.id.etDate);
        actCategory = findViewById(R.id.actCategory);
        actColor = findViewById(R.id.actColor);
        MaterialButton btnSave = findViewById(R.id.btnSave);
        MaterialButton btnDelete = findViewById(R.id.btnDelete);

        actCategory.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_dropdown_item_1line, ClothingOptions.CATEGORY_LABELS));
        actColor.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_dropdown_item_1line, ClothingOptions.COLOR_NAMES));

        int id = getIntent().getIntExtra(EXTRA_ITEM_ID, -1);
        editing = id == -1 ? null : repo.getById(id);

        if (editing != null) {
            toolbar.setTitle(R.string.title_edit_item);
            etName.setText(editing.getName());
            actCategory.setText(ClothingOptions.categoryLabel(editing.getCategory()), false);
            actColor.setText(editing.getColor(), false);
            etPrice.setText(String.valueOf(editing.getPrice()));
            dateValue = editing.getDateAdded();
            btnDelete.setVisibility(View.VISIBLE);
        } else {
            toolbar.setTitle(R.string.title_add_item);
            dateValue = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            btnDelete.setVisibility(View.GONE);
        }
        etDate.setText(dateValue);

        etDate.setOnClickListener(v -> showDatePicker());
        btnSave.setOnClickListener(v -> save());
        btnDelete.setOnClickListener(v -> confirmDelete());

        ivPhoto = findViewById(R.id.ivPhoto);
        btnRemovePhoto = findViewById(R.id.btnRemovePhoto);
        findViewById(R.id.btnTakePhoto).setOnClickListener(v -> startCamera());
        findViewById(R.id.btnChoosePhoto).setOnClickListener(v -> pickPicture.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        btnRemovePhoto.setOnClickListener(v -> {
            newPhoto = null;
            photoRemoved = editing != null;
            showPhoto();
        });

        if (savedInstanceState != null) {                       // after a rotation, or after the camera app
            String camera = savedInstanceState.getString(STATE_CAMERA_FILE);
            String chosen = savedInstanceState.getString(STATE_NEW_PHOTO);
            if (camera != null) cameraFile = new File(camera);
            if (chosen != null && new File(chosen).isFile()) newPhoto = new File(chosen);
            photoRemoved = savedInstanceState.getBoolean(STATE_PHOTO_REMOVED, false);
        }
        showPhoto();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (cameraFile != null) outState.putString(STATE_CAMERA_FILE, cameraFile.getAbsolutePath());
        if (newPhoto != null) outState.putString(STATE_NEW_PHOTO, newPhoto.getAbsolutePath());
        outState.putBoolean(STATE_PHOTO_REMOVED, photoRemoved);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        worker.shutdown();
    }

    // ------------------------------------------------------------------ photo

    /** Shows the chosen picture, else the saved one, else an empty frame. */
    private void showPhoto() {
        File shown = newPhoto;
        if (shown == null && editing != null && !photoRemoved) {
            shown = PhotoRepository.getInstance().getFile(editing.getId());
        }
        if (shown != null) {
            ivPhoto.setScaleType(ImageView.ScaleType.CENTER_CROP);
            PhotoLoader.load(ivPhoto, shown, 900);
        } else {
            PhotoLoader.clear(ivPhoto);
            ivPhoto.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            ivPhoto.setImageResource(R.drawable.ic_shirt);
        }
        btnRemovePhoto.setVisibility(shown != null ? View.VISIBLE : View.GONE);
    }

    private void startCamera() {
        try {
            File folder = new File(getCacheDir(), "camera");
            //noinspection ResultOfMethodCallIgnored
            folder.mkdirs();
            cameraFile = new File(folder, "capture_" + System.currentTimeMillis() + ".jpg");
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", cameraFile);
            takePicture.launch(uri);
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            Toast.makeText(this, R.string.photo_no_camera, Toast.LENGTH_LONG).show();
        }
    }

    /** Makes the picture small and upright on a background thread, then shows it. */
    private void processPicture(Uri source, boolean fromCamera) {
        File out = new File(getCacheDir(), "photo_" + System.currentTimeMillis() + ".jpg");
        File cameraOriginal = fromCamera ? cameraFile : null;
        worker.execute(() -> {
            try {
                PhotoFiles.processToJpeg(getApplicationContext(), source, out);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (newPhoto != null && !newPhoto.equals(out)) //noinspection ResultOfMethodCallIgnored
                        newPhoto.delete();
                    newPhoto = out;
                    photoRemoved = false;
                    showPhoto();
                });
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                runOnUiThread(() -> Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show());
            } finally {
                if (cameraOriginal != null) //noinspection ResultOfMethodCallIgnored
                    cameraOriginal.delete();
            }
        });
    }

    /** Saves the photo change for the item (LOCAL id) once the item itself is saved. */
    private void applyPhoto(int itemId) {
        try {
            if (newPhoto != null) {
                PhotoRepository.getInstance().setPhoto(itemId, newPhoto);
                newPhoto = null;
            } else if (photoRemoved) {
                PhotoRepository.getInstance().removePhoto(itemId);
            }
        } catch (IOException e) {
            Toast.makeText(this, R.string.photo_error, Toast.LENGTH_LONG).show();
        }
    }

    private void showDatePicker() {
        // The picker works in UTC milliseconds, so we format/parse in UTC too
        SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        utc.setTimeZone(TimeZone.getTimeZone("UTC"));

        long selection = MaterialDatePicker.todayInUtcMilliseconds();
        try {
            Date current = utc.parse(dateValue);
            if (current != null) selection = current.getTime();
        } catch (ParseException ignored) {
            // keep today
        }

        MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(R.string.date_picker_title)
                .setSelection(selection)
                .build();
        picker.addOnPositiveButtonClickListener(millis -> {
            dateValue = utc.format(new Date(millis));
            etDate.setText(dateValue);
        });
        picker.show(getSupportFragmentManager(), "datePicker");
    }

    private void save() {
        tilName.setError(null);
        tilCategory.setError(null);
        tilColor.setError(null);
        tilPrice.setError(null);

        String name = String.valueOf(etName.getText()).trim();
        String categoryKey = ClothingOptions.categoryKeyForLabel(
                String.valueOf(actCategory.getText()).trim());
        String color = String.valueOf(actColor.getText()).trim();
        String priceText = String.valueOf(etPrice.getText()).trim().replace(',', '.');

        boolean valid = true;
        if (name.length() < 2) {
            tilName.setError(getString(R.string.err_item_name));
            valid = false;
        }
        if (categoryKey == null) {
            tilCategory.setError(getString(R.string.err_category));
            valid = false;
        }
        if (!ClothingOptions.isValidColor(color)) {
            tilColor.setError(getString(R.string.err_color));
            valid = false;
        }
        double price = 0;
        try {
            price = Double.parseDouble(priceText);
            if (price < 0 || price > 999999) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            tilPrice.setError(getString(R.string.err_price));
            valid = false;
        }
        if (!valid) return;

        if (editing != null) {
            editing.setName(name);
            editing.setCategory(categoryKey);
            editing.setColor(color);
            editing.setPrice(price);
            editing.setDateAdded(dateValue);
            repo.update(editing);
            applyPhoto(editing.getId());
        } else {
            ClothingItem added = repo.add(new ClothingItem(0, name, categoryKey, color, price, null, dateValue));
            applyPhoto(added.getId());
        }

        Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_title)
                .setMessage(R.string.dialog_delete_message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_delete, (dialog, which) -> {
                    repo.delete(editing.getId());
                    Toast.makeText(this, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                    finish();
                })
                .show();
    }
}
