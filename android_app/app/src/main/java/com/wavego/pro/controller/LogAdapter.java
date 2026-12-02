package com.wavego.pro.controller;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Console log: one timestamped line per entry, newest at the bottom. */
public final class LogAdapter extends BaseAdapter {

    public static final class Entry {
        public final String time;
        public final String message;

        Entry(String time, String message) {
            this.time = time;
            this.message = message;
        }
    }

    private static final int MAX = 400;
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private final List<Entry> items = new ArrayList<>();
    private final LayoutInflater inflater;

    public LogAdapter(Context ctx) {
        inflater = LayoutInflater.from(ctx);
    }

    public void add(String message) {
        items.add(new Entry(FMT.format(new Date()), message));
        while (items.size() > MAX) items.remove(0);
        notifyDataSetChanged();
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Object getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = inflater.inflate(R.layout.item_log, parent, false);
        }
        Entry e = items.get(position);
        ((TextView) v.findViewById(R.id.logTime)).setText(e.time);
        ((TextView) v.findViewById(R.id.logMessage)).setText(e.message);
        return v;
    }
}
