package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterDriveBinding;

import java.util.ArrayList;
import java.util.List;

/** 手机网盘触摸列表，账号与文件共用同一条目。 */
public class DriveAdapter extends RecyclerView.Adapter<DriveAdapter.ViewHolder> {
    public static final class Item {
        public final String label;
        public final String detail;
        public final boolean directory;
        public final Object ref;

        public Item(String label, String detail, boolean directory, Object ref) {
            this.label = label;
            this.detail = detail;
            this.directory = directory;
            this.ref = ref;
        }
    }

    public interface OnClickListener {
        void onItemClick(Item item);
        boolean onItemLongClick(Item item);
    }

    private final OnClickListener listener;
    private final List<Item> items = new ArrayList<>();

    public DriveAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void addAll(List<Item> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterDriveBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Item item = items.get(position);
        holder.binding.name.setText(item.label);
        holder.binding.detail.setText(item.detail);
        holder.binding.detail.setVisibility(item.detail.isEmpty() ? View.GONE : View.VISIBLE);
        holder.binding.image.setImageResource(item.directory ? R.drawable.ic_folder : R.drawable.ic_file);
        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
        holder.itemView.setOnLongClickListener(v -> listener.onItemLongClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        private final AdapterDriveBinding binding;
        ViewHolder(AdapterDriveBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
