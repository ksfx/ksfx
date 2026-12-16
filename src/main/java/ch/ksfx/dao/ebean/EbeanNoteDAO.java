/**
 *
 * Copyright (C) 2011-2017 KSFX. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package ch.ksfx.dao.ebean;

import ch.ksfx.dao.NoteDAO;
import ch.ksfx.model.publishing.PublishingConfiguration;
import ch.ksfx.model.TimeSeries;
import ch.ksfx.model.activity.Activity;
import ch.ksfx.model.note.*;
import ch.ksfx.model.spidering.ResourceLoaderPluginConfiguration;
import ch.ksfx.model.spidering.SpideringConfiguration;
import io.ebean.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.util.Iterator;
import java.util.List;

@Repository
public class EbeanNoteDAO implements NoteDAO
{
	@Override
	public void saveOrUpdateNote(Note note)
	{
		if (note.getId() != null) {
			DB.update(note);
		} else {
			DB.save(note);
		}
	}
	
	@Override
	public List<Note> getAllNotes()
	{
		return DB.find(Note.class).findList();
	}
	
	@Override
	public List<Note> getNotesForNoteCategory(NoteCategory noteCategory)
	{
		if (noteCategory == null) {
			return DB.find(Note.class).findList();
		} else {
			return DB.find(Note.class).where().eq("noteCategory", noteCategory).findList();
		}
	}

	@Override
	public Page<Note> getNotesForPageableAndNoteCategory(Pageable pageable, NoteCategory noteCategory)
	{
		ExpressionList expressionList = DB.find(Note.class).where();

		if (noteCategory != null) {
			expressionList.eq("noteCategory", noteCategory);
		}

		expressionList.setFirstRow(new Long(pageable.getOffset()).intValue());
		expressionList.setMaxRows(pageable.getPageSize());

		if (!pageable.getSort().isUnsorted()) {
			Iterator<Sort.Order> orderIterator = pageable.getSort().iterator();
			while (orderIterator.hasNext()) {
				Sort.Order order = orderIterator.next();

				if (!order.getProperty().equals("UNSORTED")) {
					if (order.isAscending()) {
						expressionList.orderBy().asc(order.getProperty());
					}

					if (order.isDescending()) {
						expressionList.orderBy().desc(order.getProperty());
					}
				}
			}
		}

		Page<Note> page = new PageImpl<Note>(expressionList.findList(), pageable, expressionList.findCount());

		return page;
	}

	public List<NoteActivity> getNoteActivitiesForActivity(Activity activity)
	{
		return DB.find(NoteActivity.class).where().eq("activity", activity).findList();
	}
	
	public List<NoteTimeSeries> getNoteTimeSeriesForTimeSeries(TimeSeries timeSeries)
	{
		return DB.find(NoteTimeSeries.class).where().eq("timeSeries", timeSeries).findList();
	}
	
	public List<NotePublishingConfiguration> getNotePublishingConfigurationForPublishingConfiguration(PublishingConfiguration publishingConfiguration)
	{
		return DB.find(NotePublishingConfiguration.class).where().eq("publishingConfiguration", publishingConfiguration).findList();
	}
	
	public List<NoteSpideringConfiguration> getNoteSpideringConfigurationForSpideringConfiguration(SpideringConfiguration spideringConfiguration)
	{
		return DB.find(NoteSpideringConfiguration.class).where().eq("spideringConfiguration", spideringConfiguration).findList();
	}
	
	@Override
	public List<Note> searchNotes(String title, NoteCategory noteCategory, TimeSeries timeSeries, Activity activity, PublishingConfiguration publishingConfiguration, SpideringConfiguration spideringConfiguration, ResourceLoaderPluginConfiguration resourceLoaderPluginConfiguration, boolean searchMainNotes)
	{
		String sql = "SELECT DISTINCT(n.id), n.title, n.content, n.created, n.last_updated, n.note_category FROM note n LEFT JOIN note_time_series nts ON nts.note = n.id LEFT JOIN note_activity na ON na.note = n.id LEFT JOIN note_resource_loader_plugin_configuration nrlpc ON nrlpc.note = n.id" +
					" LEFT JOIN note_publishing_configuration npc ON npc.note = n.id LEFT JOIN note_spidering_configuration nsc ON nsc.note = n.id WHERE 1";
		
		if (noteCategory != null) {
			sql += " AND n.note_category = " + noteCategory.getId();
		}
		
		if (timeSeries != null) {
			sql += " AND nts.time_series = " + timeSeries.getId();
			
			if (searchMainNotes) {
				sql += " AND nts.main_note = b'1'";
			}
		}
		
		if (activity != null) {
			sql += " AND na.activity = " + activity.getId();
			
			if (searchMainNotes) {
				sql += " AND na.main_note = b'1'";
			}
		}
		
		if (publishingConfiguration != null) {
			sql += " AND npc.publishing_configuration = " + publishingConfiguration.getId();
			
			if (searchMainNotes) {
				sql += " AND npc.main_note = b'1'";
			}
		}
		
		if (spideringConfiguration != null) {
			sql += " AND nsc.spidering_configuration = " + spideringConfiguration.getId();
			
			if (searchMainNotes) {
				sql += " AND nsc.main_note = b'1'";
			}
		}
		
		if (resourceLoaderPluginConfiguration != null) {
			sql += " AND nrlpc.resource_loader_plugin_configuration = " + resourceLoaderPluginConfiguration.getId();
			
			if (searchMainNotes) {
				sql += " AND nrlpc.main_note = b'1'";
			}
		}
		
		System.out.println(sql);
		
		RawSql rawSql = RawSqlBuilder
							.parse(sql)
							.columnMappingIgnore("n.note_category")
							//.columnMappingIgnore("nts.time_series")
							//.columnMappingIgnore("na.activity")
							//.columnMappingIgnore("npc.publishing_configuration")
							//.columnMappingIgnore("nsc.spidering_configuration")
							//.columnMappingIgnore("nrlpc.resource_loader_plugin_configuration")
							.columnMapping("DISTINCT(n.id)","id")
							.columnMapping("n.title","title")
							.columnMapping("n.content","content")
							.columnMapping("n.created","created")
							.columnMapping("n.last_updated","lastUpdated")
							.create();
						
		Query<Note> query = DB.find(Note.class);
		query.setRawSql(rawSql);
		
		return query.findList();	
	}
	
	@Override
	public Note getNoteForId(Long noteId)
	{
		return DB.find(Note.class, noteId);
	}
	
	@Override
	public void deleteNote(Note note)
	{
		for (NoteFile noteFile : note.getNoteFiles()) {
			DB.delete(noteFile);
		}
		
		for (NoteActivity noteActivity : note.getNoteActivities()) {
			DB.delete(noteActivity);
		}
		
		for (NoteTimeSeries noteTimeSeries : note.getNoteTimeSeries()) {
			DB.delete(noteTimeSeries);
		}
		
		for (NotePublishingConfiguration notePublishingConfiguration : note.getNotePublishingConfigurations()) {
			DB.delete(notePublishingConfiguration);	
		}
		
		for (NoteSpideringConfiguration noteSpideringConfiguration : note.getNoteSpideringConfigurations()) {
			DB.delete(noteSpideringConfiguration);	
		}
		
		DB.delete(note);
	}
	
	@Override
	public void saveOrUpdateNoteCategory(NoteCategory noteCategory)
	{
		if (noteCategory.getId() != null) {
			DB.update(noteCategory);
		} else {
			DB.save(noteCategory);
		}
	}
	
	@Override
	public List<NoteCategory> getAllNoteCategories()
	{
		return DB.find(NoteCategory.class).findList();
	}
	
	@Override
	public NoteCategory getNoteCategoryForId(Long noteCategoryId)
	{
		return DB.find(NoteCategory.class, noteCategoryId);
	}
	
	@Override
	public void deleteNoteCategory(NoteCategory noteCategory)
	{
		DB.delete(noteCategory);
	}
	
	@Override
	public NoteFile getNoteFileForId(Long noteFileId)
	{
		return DB.find(NoteFile.class, noteFileId);
	}

	@Override
	public Page<NoteFile> getNoteFilesForPageableAndNote(Pageable pageable, Note note)
	{
		ExpressionList expressionList = DB.find(NoteFile.class).where();

		if (note != null) {
			expressionList.eq("note", note);
		}

		expressionList.setFirstRow(new Long(pageable.getOffset()).intValue());
		expressionList.setMaxRows(pageable.getPageSize());

		if (!pageable.getSort().isUnsorted()) {
			Iterator<Sort.Order> orderIterator = pageable.getSort().iterator();
			while (orderIterator.hasNext()) {
				Sort.Order order = orderIterator.next();

				if (!order.getProperty().equals("UNSORTED")) {
					if (order.isAscending()) {
						expressionList.orderBy().asc(order.getProperty());
					}

					if (order.isDescending()) {
						expressionList.orderBy().desc(order.getProperty());
					}
				}
			}
		}

		Page<NoteFile> page = new PageImpl<NoteFile>(expressionList.findList(), pageable, expressionList.findCount());

		return page;
	}

	@Override
	public void deleteNoteFile(NoteFile noteFile)
	{
		DB.delete(noteFile);
	}
	
	@Override
	public void saveOrUpdateNoteFile(NoteFile noteFile)
	{
		if (noteFile.getId() != null) {
			DB.update(noteFile);
		} else {
			DB.save(noteFile);
		}
	}
	
	@Override
	public NoteTimeSeries getNoteTimeSeriesForId(Long noteTimeSeriesId)
	{
		return DB.find(NoteTimeSeries.class, noteTimeSeriesId);
	}
	
	@Override
	public void saveOrUpdateNoteTimeSeries(NoteTimeSeries noteTimeSeries)
	{
		if (noteTimeSeries.getId() != null) {
			DB.update(noteTimeSeries);
		} else {
			DB.save(noteTimeSeries);
		}
	}
	
	@Override
	public void deleteNoteTimeSeries(NoteTimeSeries noteTimeSeries)
	{
		DB.delete(noteTimeSeries);
	}
	
	@Override
	public NoteActivity getNoteActivityForId(Long noteActivityId)
	{
		return DB.find(NoteActivity.class, noteActivityId);
	}
	
	@Override
	public void saveOrUpdateNoteActivity(NoteActivity noteActivity)
	{
		if (noteActivity.getId() != null) {
			DB.update(noteActivity);
		} else {
			DB.save(noteActivity);
		}
	}
	
	@Override
	public void deleteNoteActivity(NoteActivity noteActivity)
	{
		DB.delete(noteActivity);
	}
	
	@Override
	public NoteSpideringConfiguration getNoteSpideringConfigurationForId(Long noteSpideringConfigurationId)
	{
		return DB.find(NoteSpideringConfiguration.class, noteSpideringConfigurationId);
	}
	
	@Override
	public void saveOrUpdateNoteSpideringConfiguration(NoteSpideringConfiguration noteSpideringConfiguration)
	{
		if (noteSpideringConfiguration.getId() != null) {
			DB.update(noteSpideringConfiguration);
		} else {
			DB.save(noteSpideringConfiguration);
		}
	}
	
	@Override
	public void deleteNoteSpideringConfiguration(NoteSpideringConfiguration noteSpideringConfiguration)
	{
		DB.delete(noteSpideringConfiguration);
	}
	
	@Override
	public NotePublishingConfiguration getNotePublishingConfigurationForId(Long notePublishingConfigurationId)
	{
		return DB.find(NotePublishingConfiguration.class, notePublishingConfigurationId);
	}
	
	@Override
	public void saveOrUpdateNotePublishingConfiguration(NotePublishingConfiguration notePublishingConfiguration)
	{
		if (notePublishingConfiguration.getId() != null) {
			DB.update(notePublishingConfiguration);
		} else {
			DB.save(notePublishingConfiguration);
		}
	}
	
	@Override
	public void deleteNotePublishingConfiguration(NotePublishingConfiguration notePublishingConfiguration)
	{
		DB.delete(notePublishingConfiguration);
	}
	
	@Override
	public NoteResourceLoaderPluginConfiguration getNoteResourceLoaderPluginConfigurationForId(Long noteResourceLoaderPluginConfigurationId)
	{
		return DB.find(NoteResourceLoaderPluginConfiguration.class, noteResourceLoaderPluginConfigurationId);
	}
	
	@Override
	public void saveOrUpdateNoteResourceLoaderPluginConfiguration(NoteResourceLoaderPluginConfiguration noteResourceLoaderPluginConfiguration)
	{
		if (noteResourceLoaderPluginConfiguration.getId() != null) {
			DB.update(noteResourceLoaderPluginConfiguration);
		} else {
			DB.save(noteResourceLoaderPluginConfiguration);
		}
	}
	
	@Override
	public void deleteNoteResourceLoaderPluginConfiguration(NoteResourceLoaderPluginConfiguration noteResourceLoaderPluginConfiguration)
	{
		DB.delete(noteResourceLoaderPluginConfiguration);
	}
	
	@Override
	public NoteNote getNoteNoteForId(Long noteNoteId)
	{
		return DB.find(NoteNote.class, noteNoteId);
	}
	
	@Override
	public void saveOrUpdateNoteNote(NoteNote noteNote)
	{
		if (noteNote.getId() != null) {
			DB.update(noteNote);
		} else {
			DB.save(noteNote);
		}
	}
	
	@Override
	public void deleteNoteNote(NoteNote noteNote)
	{
		DB.delete(noteNote);
	}
}
