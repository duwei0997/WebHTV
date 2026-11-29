package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterDriveBinding;

import java.util.ArrayList;
import java.util.List;

/**
 * 全屏网盘页的列表适配器。账号与目录条目统一成 Item，图标按是否目录区分。
 */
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
        // 文件夹图标由左侧 image 统一呈现，名字里不再拼 emoji，避免一大一小两个图标。
        holder.binding.name.setText(item.label);
        holder.binding.image.setImageResource(item.directory ? R.drawable.ic_folder : R.drawable.ic_file);
        // marquee 只在 view 处于 selected 状态才滚动。跟随遥控器焦点：
        // 条目被选中时名字开始滚动、选走即停，符合 TV 上的操作预期。
        holder.binding.name.setSelected(holder.itemView.hasFocus());
        holder.itemView.setOnFocusChangeListener((v, hasFocus) -> holder.binding.name.setSelected(hasFocus));
        holder.binding.getRoot().setOnClickListener(v -> listener.onItemClick(item));
        holder.binding.getRoot().setOnLongClickListener(v -> listener.onItemLongClick(item));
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
