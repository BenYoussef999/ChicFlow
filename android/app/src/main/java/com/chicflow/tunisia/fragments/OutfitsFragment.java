package com.chicflow.tunisia.fragments;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.chicflow.tunisia.R;
import com.chicflow.tunisia.activities.ChallengeActivity;
import com.chicflow.tunisia.activities.SavedOutfitsActivity;
import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.network.AiProblem;
import com.chicflow.tunisia.network.AiSuggestion;
import com.chicflow.tunisia.repository.AiRepository;
import com.chicflow.tunisia.repository.OutfitRepository;
import com.chicflow.tunisia.repository.WardrobeRepository;
import com.chicflow.tunisia.utils.AiOutfitResolver;
import com.chicflow.tunisia.utils.Occasions;
import com.chicflow.tunisia.utils.OutfitGenerator;
import com.chicflow.tunisia.utils.OutfitViews;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Smart Outfit tab: choose an occasion, get an outfit, save it as a favorite.
 *
 * The outfit comes from the AI assistant (through the server) when there is a connection, and is labeled
 * "AI suggestion". If the AI cannot be used (offline, busy, unusable answer...) the app builds an outfit
 * with its own simple rules, and labels it "Rule-based suggestion". The label always tells the truth.
 */
public class OutfitsFragment extends Fragment {

    private ChipGroup chipOccasions;
    private View cardResult;
    private TextView tvName, tvSource, tvExplanation, tvNotEnough, tvAiStatus;
    private View btnSuggest, btnTryAnother;
    private LinearLayout containerPieces;
    private MaterialButton btnSave;

    private Outfit current;            // the outfit being shown (not stored until saved)
    private boolean currentSaved;
    private Set<Integer> lastIds = null;   // pieces of the previous suggestion
    private int requestCounter = 0;        // an answer from the AI is used only if it belongs to the LAST request
    private boolean waiting = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_outfits, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        chipOccasions = view.findViewById(R.id.chipOccasions);
        cardResult = view.findViewById(R.id.cardResult);
        tvName = view.findViewById(R.id.tvResultName);
        tvSource = view.findViewById(R.id.tvResultSource);
        tvExplanation = view.findViewById(R.id.tvResultExplanation);
        tvNotEnough = view.findViewById(R.id.tvNotEnough);
        tvAiStatus = view.findViewById(R.id.tvAiStatus);
        containerPieces = view.findViewById(R.id.containerPieces);
        btnSave = view.findViewById(R.id.btnSaveFavorite);

        btnSuggest = view.findViewById(R.id.btnSuggest);
        btnTryAnother = view.findViewById(R.id.btnTryAnother);
        btnSuggest.setOnClickListener(v -> generate());
        btnTryAnother.setOnClickListener(v -> generate());
        btnSave.setOnClickListener(v -> saveCurrent());

        view.findViewById(R.id.btnChallenge).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), ChallengeActivity.class)));
        view.findViewById(R.id.btnSavedOutfits).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SavedOutfitsActivity.class)));
    }

    private String selectedOccasion() {
        int id = chipOccasions.getCheckedChipId();
        if (id == R.id.chipWork) return "work";
        if (id == R.id.chipCasual) return "casual";
        if (id == R.id.chipEvent) return "event";
        return "university";
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        requestCounter++;          // an AI answer that arrives after this screen is gone is ignored
        waiting = false;
    }

    private void generate() {
        if (waiting) return;
        String occasion = selectedOccasion();
        List<ClothingItem> wardrobe = WardrobeRepository.getInstance().getAll();

        // The AI can only use clothes the server already knows (synced). Not enough of them: rules right away.
        if (AiOutfitResolver.countKnownByServer(wardrobe) < AiOutfitResolver.MIN_ITEMS) {
            showRuleBased(occasion, wardrobe, AiProblem.NOT_SYNCED, "");
            return;
        }

        final int myRequest = ++requestCounter;
        setWaiting(true);
        new AiRepository(requireContext()).suggest(occasion, new AiRepository.Callback() {
            @Override
            public void onSuggestion(AiSuggestion suggestion) {
                if (!isAdded() || myRequest != requestCounter) return;
                setWaiting(false);
                List<ClothingItem> nowWardrobe = WardrobeRepository.getInstance().getAll();
                List<ClothingItem> pieces = AiOutfitResolver.resolve(suggestion, occasion, nowWardrobe);
                if (pieces == null) {
                    showRuleBased(occasion, nowWardrobe, AiProblem.BAD_ANSWER, "");     // a piece is missing on the phone: do not trust it
                } else {
                    showAi(suggestion, occasion, pieces);
                }
            }

            @Override
            public void onUnavailable(AiProblem problem, String serverMessage) {
                if (!isAdded() || myRequest != requestCounter) return;
                setWaiting(false);
                showRuleBased(occasion, WardrobeRepository.getInstance().getAll(), problem, serverMessage);
            }
        });
    }

    private void setWaiting(boolean value) {
        waiting = value;
        btnSuggest.setEnabled(!value);
        btnTryAnother.setEnabled(!value);
        if (value) {
            tvAiStatus.setText(R.string.ai_asking);
            tvAiStatus.setVisibility(View.VISIBLE);
            tvNotEnough.setVisibility(View.GONE);
        } else {
            tvAiStatus.setVisibility(View.GONE);
        }
    }

    /** The AI's outfit, already checked by the server and by the app. Label: "AI suggestion". */
    private void showAi(AiSuggestion suggestion, String occasion, List<ClothingItem> pieces) {
        tvNotEnough.setVisibility(View.GONE);

        List<Integer> ids = new ArrayList<>();
        Set<Integer> pieceIds = new HashSet<>();
        for (ClothingItem item : pieces) {
            ids.add(item.getId());
            pieceIds.add(item.getId());
        }
        lastIds = pieceIds;

        show(new Outfit(0, suggestion.name, occasion, suggestion.explanation, Outfit.SOURCE_AI, false, ids), pieces);
    }

    /** The app's own simple rules (no AI). Label: "Rule-based suggestion", plus a note saying why. */
    private void showRuleBased(String occasion, List<ClothingItem> wardrobe, AiProblem problem, String serverMessage) {
        // Ask again (up to 100 times, it is instant) if we got exactly the same pieces as last time
        OutfitGenerator.Suggestion suggestion = null;
        for (int attempt = 0; attempt < 100; attempt++) {
            suggestion = OutfitGenerator.suggest(wardrobe, occasion);
            if (suggestion == null) break;
            Set<Integer> pieceIds = new HashSet<>();
            for (ClothingItem item : suggestion.items) {
                pieceIds.add(item.getId());
            }
            if (!pieceIds.equals(lastIds)) {
                lastIds = pieceIds;
                break;
            }
        }

        if (suggestion == null) {
            current = null;
            cardResult.setVisibility(View.GONE);
            tvAiStatus.setVisibility(View.GONE);
            tvNotEnough.setVisibility(View.VISIBLE);
            return;
        }
        tvNotEnough.setVisibility(View.GONE);

        List<Integer> ids = new ArrayList<>();
        for (ClothingItem item : suggestion.items) {
            ids.add(item.getId());
        }
        show(new Outfit(0, Occasions.label(occasion) + " look", occasion,
                suggestion.explanation, Outfit.SOURCE_RULES, false, ids), suggestion.items);

        tvAiStatus.setText(noteFor(problem, serverMessage));
        tvAiStatus.setVisibility(View.VISIBLE);
    }

    /** The sentence that says WHY this is not an AI suggestion. */
    private String noteFor(AiProblem problem, String serverMessage) {
        switch (problem) {
            case NOT_SYNCED:
                return getString(R.string.ai_note_not_synced);
            case OFFLINE:
                return getString(R.string.ai_note_offline);
            case NOT_CONFIGURED:
                return getString(R.string.ai_note_not_configured);
            case BUSY:
                return serverMessage.isEmpty() ? getString(R.string.ai_note_error)
                        : getString(R.string.ai_note_busy, serverMessage);
            case BAD_ANSWER:
                return getString(R.string.ai_note_bad_answer);
            default:
                return getString(R.string.ai_note_error);
        }
    }

    private void show(Outfit outfit, List<ClothingItem> pieces) {
        current = outfit;
        currentSaved = false;

        tvName.setText(outfit.getName());
        tvSource.setText(Occasions.sourceLabel(outfit.getSource()));
        tvExplanation.setText(outfit.getExplanation());
        OutfitViews.bindPieces(getLayoutInflater(), containerPieces, pieces);
        btnSave.setText(R.string.btn_save_favorite);
        btnSave.setEnabled(true);
        cardResult.setVisibility(View.VISIBLE);
    }

    private void saveCurrent() {
        if (current == null || currentSaved) return;
        current.setFavorite(true);
        OutfitRepository.getInstance().add(current);
        currentSaved = true;
        btnSave.setText(R.string.btn_saved);
        btnSave.setEnabled(false);
        Toast.makeText(requireContext(), R.string.toast_outfit_saved, Toast.LENGTH_SHORT).show();
    }
}
