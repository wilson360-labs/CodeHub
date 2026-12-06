package com.codehub.app.codesu.ui.home;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.List;

import com.codehub.app.codesu.App;
import com.codehub.app.codesu.MainActivity;
import com.codehub.app.codesu.R;
import com.codehub.app.codesu.acc.Prefs;
import com.codehub.app.codesu.acc.Versions;
import com.codehub.app.codesu.databinding.CodesuFragmentHomeBinding;
import com.codehub.app.codesu.model.AppInfo;
import com.codehub.app.codesu.util.CapsuleToast;

public class HomeFragment extends Fragment {

    private CodesuFragmentHomeBinding binding;
    private HomeViewModel homeViewModel;
    private HomeRecyclerViewAdapter adapter;
    private CardView searchLayout;
    private EditText searchEditText;

    public View onCreateView(@NonNull LayoutInflater inflater,
                             ViewGroup container, Bundle savedInstanceState) {
        homeViewModel = new ViewModelProvider(this).get(HomeViewModel.class);
        binding = CodesuFragmentHomeBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.homeRecyclerView.setLayoutManager(new LinearLayoutManager(getContext()));
        if (App.isFirstRun) {
            InfoDialog infoDialog = new InfoDialog(getContext());
            infoDialog.show();
            App.isFirstRun = false;
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        searchLayout = ((MainActivity) requireActivity()).getSearchLayout();
        searchEditText = ((MainActivity) requireActivity()).getSearchEditText();
        setObservers();
        setListeners();
    }

    @Override
    public void onResume() {
        super.onResume();
        homeViewModel.refreshList();
        searchEditText.setText("");
        refreshUpdateHint();
    }

    @Override
    public void onStop() {
        super.onStop();
        homeViewModel.clearList();
        searchLayout.setVisibility(View.GONE);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        homeViewModel.getAppsList().removeObservers(getViewLifecycleOwner());
        binding = null;
    }

    private void setObservers() {
        homeViewModel.getAppsList().observe(getViewLifecycleOwner(), new Observer<List<AppInfo>>() {
            @Override
            public void onChanged(List<AppInfo> appInfos) {
                setAdapter();
                if (appInfos.isEmpty()) {
                    binding.allDead.setAlpha(1f);
                    binding.killAllBtn.setVisibility(View.GONE);
                    searchLayout.setVisibility(View.GONE);
                    binding.allDead.setVisibility(View.VISIBLE);
                } else {
                    binding.killAllBtn.setAlpha(1f);
                    searchLayout.setAlpha(1f);
                    binding.allDead.setVisibility(View.GONE);
                    binding.killAllBtn.setVisibility(View.VISIBLE);
                    searchLayout.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private void setListeners() {
        binding.updatesRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Bundle args = new Bundle();
                args.putString("acc_screen", "updates");
                Navigation.findNavController(v).navigate(R.id.navigation_cache, args);
            }
        });
        binding.refreshLayout.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
                homeViewModel.refreshList();
                binding.refreshLayout.setRefreshing(false);
            }
        });
        binding.killAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CapsuleToast capsuleToast = CapsuleToast.showLoading(getActivity(), "Cerrando apps");
                homeViewModel.onKillAllAppsClicked(new HomeViewModel.OnResultListener() {
                    @Override
                    public void onKillSuccessfully(int count) {
                        if (count == 1)
                            capsuleToast.updateSuccess("1 app is dead");
                        else
                            capsuleToast.updateSuccess(count + " apps are dead");
                    }

                    @Override
                    public void onKillFailed() {
                        capsuleToast.updateError("Failed");
                        InfoDialog infoDialog = new InfoDialog(getContext());
                        infoDialog.show();
                    }
                });
            }
        });

        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
            }

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (adapter != null)
                    adapter.filterList(s.toString());
            }
        });
    }


    private void refreshUpdateHint() {
        if (binding == null) return;
        String hint = "Buscar una nueva versión de CodeHub";
        try {
            Prefs prefs = new Prefs(requireContext());
            String remote = prefs.getUpdateVersion();
            String installed = requireContext().getPackageManager()
                    .getPackageInfo(requireContext().getPackageName(), 0).versionName;
            if (remote != null && installed != null && Versions.INSTANCE.isNewer(remote, installed)) {
                hint = "CodeHub " + remote + " disponible";
            }
        } catch (Exception ignored) {
        }
        binding.updatesSubtitle.setText(hint);
    }

    private void setAdapter() {
        adapter = new HomeRecyclerViewAdapter(homeViewModel.getAppsList().getValue(), new HomeRecyclerViewAdapter.onItemClickListener() {
            @Override
            public void onKillButtonClicked(String pkgName, String name) {
                CapsuleToast capsuleToast = CapsuleToast.showLoading(getActivity(), "Cerrando apps");
                homeViewModel.onKillSingleAppClicked(pkgName, new HomeViewModel.OnResultListener() {
                    @Override
                    public void onKillSuccessfully(int count) {
                        adapter.itemKilled(pkgName);
                        capsuleToast.updateSuccess("\"" + name + "\" is dead");
                        homeViewModel.checkForRefresh();
                    }

                    @Override
                    public void onKillFailed() {
                        capsuleToast.updateError("Failed");
                        InfoDialog infoDialog = new InfoDialog(getContext());
                        infoDialog.show();
                    }
                });
            }

            @Override
            public void onAppInfoLongClicked(View v, String pkgName) {
                ClipboardManager clipboardManager = (ClipboardManager) App.context.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clipData = ClipData.newPlainText("pkgName", pkgName);
                clipboardManager.setPrimaryClip(clipData);
                CapsuleToast.showInfo(getActivity(), "Paquete copiado al portapapeles");
            }
        });
        binding.homeRecyclerView.swapAdapter(adapter, true);
    }
}