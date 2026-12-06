package com.codehub.app.codesu;

import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.navigation.NavController;
import androidx.navigation.NavDestination;
import androidx.navigation.fragment.NavHostFragment;

import com.codehub.app.codesu.databinding.CodesuActivityMainBinding;
import com.codehub.app.codesu.util.PowerGuard;

public class MainActivity extends AppCompatActivity {

    private CodesuActivityMainBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        WindowCompat.getInsetsController(window, window.getDecorView())
                .setAppearanceLightNavigationBars(false);

        binding = CodesuActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        App.setAppThemeMode();
        NavHostFragment navHostFragment = (NavHostFragment) getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment_activity_main);
        NavController navController = navHostFragment.getNavController();

        ViewCompat.setOnApplyWindowInsetsListener(binding.codesuToolbar, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(
                    v.getPaddingLeft(),
                    insets.top,
                    v.getPaddingRight(),
                    v.getPaddingBottom()
            );
            return windowInsets;
        });

        // Keep CodeSu's tab bar above Android's gesture/three-button navigation area.
        ViewCompat.setOnApplyWindowInsetsListener(binding.navView, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), insets.bottom);
            return windowInsets;
        });

        // CodeHub Inicio abre "Actualizaciones" con este extra (acc_screen=updates).
        String accScreen = getIntent() != null ? getIntent().getStringExtra("acc_screen") : null;
        if ("updates".equals(accScreen) && navController.getCurrentDestination() != null
                && navController.getCurrentDestination().getId() != R.id.navigation_cache) {
            Bundle args = new Bundle();
            args.putString("acc_screen", "updates");
            navController.navigate(R.id.navigation_cache, args);
        }

        binding.searchEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
                v.clearFocus();
                return true;
            }
            return false;
        });

        binding.searchLayout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                binding.searchEditText.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null)
                    imm.showSoftInput(binding.searchEditText, InputMethodManager.SHOW_IMPLICIT);
            }
        });

        navController.addOnDestinationChangedListener((controller, destination, arguments) ->
                updateSelectedTab(destination));
        updateSelectedTab(navController.getCurrentDestination());

        // Navegación manual para mantener el tab bar ligero y sin el tema
        // Material que causaba el crash anterior de BottomNavigationView.
        View.OnClickListener navListener = v -> {
            int id = v.getId();
            int destinationId = id == R.id.nav_home ? R.id.navigation_home
                    : id == R.id.nav_excluded ? R.id.navigation_excluded
                    : id == R.id.nav_code_engine ? R.id.navigation_code_engine
                    : id == R.id.nav_settings ? R.id.navigation_settings
                    : id == R.id.nav_cache ? R.id.navigation_cache
                    : id == R.id.nav_debloater ? R.id.navigation_debloater : 0;
            if (destinationId == 0 || navController.getCurrentDestination() == null
                    || navController.getCurrentDestination().getId() == destinationId)
                return;
            if (!navController.popBackStack(destinationId, false))
                navController.navigate(destinationId);
        };
        binding.navHome.setOnClickListener(navListener);
        binding.navExcluded.setOnClickListener(navListener);
        binding.navCodeEngine.setOnClickListener(navListener);
        binding.navSettings.setOnClickListener(navListener);
        binding.navCache.setOnClickListener(navListener);
        binding.navDebloater.setOnClickListener(navListener);
    }

    private void updateSelectedTab(NavDestination destination) {
        if (destination == null || binding == null) return;
        setTabSelected(binding.navHome, destination.getId() == R.id.navigation_home);
        setTabSelected(binding.navExcluded, destination.getId() == R.id.navigation_excluded);
        setTabSelected(binding.navCodeEngine, destination.getId() == R.id.navigation_code_engine);
        setTabSelected(binding.navSettings, destination.getId() == R.id.navigation_settings);
        setTabSelected(binding.navCache, destination.getId() == R.id.navigation_cache);
        setTabSelected(binding.navDebloater, destination.getId() == R.id.navigation_debloater);
    }

    private void setTabSelected(View tab, boolean selected) {
        tab.setSelected(selected);
        tab.setAlpha(selected ? 1f : 0.62f);
    }

    @Override
    protected void onStart() {
        super.onStart();
        PowerGuard.start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected void onPause() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        PowerGuard.stop(this);
    }

    public CardView getSearchLayout() {
        return binding.searchLayout;
    }

    public EditText getSearchEditText() {
        return binding.searchEditText;
    }
}
