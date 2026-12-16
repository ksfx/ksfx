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

package ch.ksfx.model.note;

import ch.ksfx.model.spidering.SpideringConfiguration;

import jakarta.persistence.*;


@Entity
@Table(name = "note_spidering_configuration")
public class NoteSpideringConfiguration
{
	@Id
	@GeneratedValue(strategy = GenerationType.AUTO)
	private Long id;
	@ManyToOne
	@JoinColumn(name = "note")
	private Note note;
	@ManyToOne
	@JoinColumn(name = "spidering_configuration")
	private SpideringConfiguration spideringConfiguration;
	private boolean mainNote;
	
	public Long getId()
	{
		return id;
	}	
	
	public void setId(Long id)
	{
		this.id = id;
	}
	
	public Note getNote()
	{
		return note;
	}
	
	public void setNote(Note note)
	{
		this.note = note;
	}
	
	public SpideringConfiguration getSpideringConfiguration()
	{
		return spideringConfiguration;
	}
	
	public void setSpideringConfiguration(SpideringConfiguration spideringConfiguration)
	{
		this.spideringConfiguration = spideringConfiguration;
	}
	
	public boolean getMainNote()
	{
		return mainNote;
	}
	
	public void setMainNote(boolean mainNote)
	{
		this.mainNote = mainNote;
	}
}

