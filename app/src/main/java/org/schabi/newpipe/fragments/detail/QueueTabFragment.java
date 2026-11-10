package org.schabi.newpipe.fragments.detail;

import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.schabi.newpipe.R;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.util.NavigationHelper;

import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * Tab under the video showing the current play queue: tap a row to play it, tap the cross to
 * remove it. The button opens the full queue screen for reordering.
 */
public class QueueTabFragment extends Fragment {
    private RecyclerView list;
    private TextView header;
    private PlayQueue queue;
    private Disposable queueEvents;
    private final QueueAdapter adapter = new QueueAdapter();

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final float d = getResources().getDisplayMetrics().density;
        final LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);

        final LinearLayout top = new LinearLayout(requireContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding((int) (16 * d), (int) (8 * d), (int) (8 * d), (int) (4 * d));
        header = new TextView(requireContext());
        header.setTextSize(14);
        top.addView(header, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Button edit = new Button(requireContext(), null,
                android.R.attr.buttonBarButtonStyle);
        edit.setText(R.string.queue_edit);
        edit.setOnClickListener(v -> NavigationHelper.openPlayQueue(requireContext()));
        top.addView(edit);
        root.addView(top);

        list = new RecyclerView(requireContext());
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(adapter);
        list.setPadding(0, 0, 0, (int) (56 * d));
        list.setClipToPadding(false);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        bindQueue();
    }

    @Override
    public void setUserVisibleHint(final boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        if (isVisibleToUser && list != null) {
            bindQueue();
        }
    }

    @Override
    public void onPause() {
        disposeEvents();
        super.onPause();
    }

    private void disposeEvents() {
        if (queueEvents != null) {
            queueEvents.dispose();
            queueEvents = null;
        }
    }

    private void bindQueue() {
        final Fragment parent = getParentFragment();
        final PlayQueue current = parent instanceof VideoDetailFragment
                ? ((VideoDetailFragment) parent).getQueueForTab() : null;
        if (current != queue || queueEvents == null) {
            disposeEvents();
            queue = current;
            // The event stream only exists once the queue has been initialised by the player.
            if (queue != null && !queue.isDisposed() && queue.getBroadcastReceiver() != null) {
                queueEvents = queue.getBroadcastReceiver()
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(event -> refresh(), error -> { });
            }
        }
        refresh();
    }

    private void refresh() {
        if (list == null) {
            return;
        }
        final int size = queue == null ? 0 : queue.size();
        header.setText(size == 0 ? getString(R.string.queue_empty)
                : getString(R.string.queue_count, size));
        adapter.notifyDataSetChanged();
    }

    private final class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
            final float d = parent.getResources().getDisplayMetrics().density;
            final LinearLayout row = new LinearLayout(parent.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding((int) (16 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
            row.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final LinearLayout texts = new LinearLayout(parent.getContext());
            texts.setOrientation(LinearLayout.VERTICAL);
            final TextView title = new TextView(parent.getContext());
            title.setTextSize(14);
            title.setMaxLines(2);
            final TextView sub = new TextView(parent.getContext());
            sub.setTextSize(12);
            sub.setAlpha(0.7f);
            texts.addView(title);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final TextView remove = new TextView(parent.getContext());
            remove.setText("✕");
            remove.setTextSize(18);
            remove.setPadding((int) (14 * d), (int) (8 * d), (int) (14 * d), (int) (8 * d));
            row.addView(remove);
            return new Holder(row, title, sub, remove);
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position) {
            final PlayQueue current = queue;
            if (current == null) {
                return;
            }
            final List<PlayQueueItem> items = current.getStreams();
            if (position >= items.size()) {
                return;
            }
            final PlayQueueItem item = items.get(position);
            final boolean playing = position == current.getIndex();
            holder.title.setText((playing ? "▶ " : "") + item.getTitle());
            holder.title.setTypeface(null, playing ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            holder.sub.setText(item.getUploader());
            holder.itemView.setOnClickListener(v -> {
                final int pos = holder.getBindingAdapterPosition();
                if (queue != null && pos != RecyclerView.NO_POSITION) {
                    queue.setIndex(pos);
                }
            });
            holder.remove.setOnClickListener(v -> {
                final int pos = holder.getBindingAdapterPosition();
                if (queue != null && pos != RecyclerView.NO_POSITION) {
                    queue.remove(pos);
                }
            });
        }

        @Override
        public int getItemCount() {
            final PlayQueue current = queue;
            return current == null ? 0 : current.getStreams().size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView sub;
            final TextView remove;

            Holder(@NonNull final View itemView, final TextView title, final TextView sub,
                   final TextView remove) {
                super(itemView);
                this.title = title;
                this.sub = sub;
                this.remove = remove;
            }
        }
    }
}
