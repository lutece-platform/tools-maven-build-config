/*
 * Copyright (c) 2002-2026, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */
package fr.paris.lutece.tools.buildconfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import fr.paris.lutece.utils.sql.SqlRegexpHelper;

/**
 * Guard of LUT-36241 : the rules of ant/build.properties run case-insensitively on every line, so a type keyword matched without
 * word boundaries also renames the identifiers that contain it (the former postgresql.9, datetime, turned the starting_datetime
 * column of appointment-importer into starting_timestamp). Every rule of every engine, applied alone, must leave alone the
 * identifiers x_&lt;keyword&gt; and &lt;keyword&gt;_x. A keyword written as a whole word inside a string (a dotted i18n key, a
 * sentence) is still rewritten by most rules : only the JSON rule of HSQLDB, whose case exists in init_db_forms.sql, excludes it.
 */
public class KeywordBoundaryRulesTest
{
    private static final String BUILD_PROPERTIES = "/build-config/ant/build.properties";
    private static final String [ ] ENGINES = { "hsqldb", "mysql", "oracle", "postgresql" };

    // The type keywords and the words of the clauses rewritten by the rules
    private static final String [ ] KEYWORDS = {
        "datetime", "timestamp", "date", "time", "int", "integer", "tinyint", "smallint", "mediumint", "bigint", "serial", "bigserial",
        "smallserial", "text", "tinytext", "mediumtext", "longtext", "json", "blob", "longblob", "varchar", "varbinary", "long",
        "longvarchar", "longvarbinary", "bytea", "clob", "double", "float", "boolean", "bool", "enum", "auto_increment", "identity",
        "true", "false", "default", "engine", "collate", "unique", "key", "index", "exists", "database", "sql_mode",
    };

    private static Properties buildProperties( ) throws IOException
    {
        Properties properties = new Properties( );
        try ( InputStream in = KeywordBoundaryRulesTest.class.getResourceAsStream( BUILD_PROPERTIES ) )
        {
            assertNotNull( in, BUILD_PROPERTIES );
            properties.load( in );
        }
        return properties;
    }

    private static SqlRegexpHelper helper( String strDbms ) throws Exception
    {
        return new SqlRegexpHelper( ( ) -> KeywordBoundaryRulesTest.class.getResourceAsStream( BUILD_PROPERTIES ), strDbms );
    }

    private static SqlRegexpHelper singleRule( Properties properties, String strDbms, String strIndex ) throws Exception
    {
        Properties single = new Properties( );
        single.setProperty( "regexp." + strDbms + ".list", strIndex );
        single.setProperty( "regexp." + strDbms + "." + strIndex, properties.getProperty( "regexp." + strDbms + "." + strIndex ) );
        single.setProperty( "replace." + strDbms + "." + strIndex, properties.getProperty( "replace." + strDbms + "." + strIndex, "" ) );
        ByteArrayOutputStream out = new ByteArrayOutputStream( );
        single.store( out, null );
        byte [ ] bytes = out.toByteArray( );
        return new SqlRegexpHelper( ( ) -> new ByteArrayInputStream( bytes ), strDbms );
    }

    private static List<String> identifierLines( )
    {
        List<String> listLines = new ArrayList<>( );
        for ( String strKeyword : KEYWORDS )
        {
            for ( String strWord : new String [ ] { strKeyword, strKeyword.toUpperCase( Locale.ROOT ) } )
            {
                listLines.add( "    x_" + strWord + " INT NULL," );
                listLines.add( "    " + strWord + "_x INT NULL," );
                listLines.add( "    is" + strWord + "x INT," );
                listLines.add( "CREATE INDEX idx_" + strWord + " ON t_" + strWord + " (x_" + strWord + ", " + strWord + "_x);" );
                listLines.add( "SELECT x_" + strWord + ", " + strWord + "_x FROM t WHERE x_" + strWord + " = " + strWord + "_x;" );
                listLines.add( "UPDATE t SET x_" + strWord + " = 1, " + strWord + "_x = 2 WHERE id = 3;" );
                listLines.add( "INSERT INTO t (x_" + strWord + ", " + strWord + "_x) VALUES (1, 2);" );
            }
        }
        // a column whose name ends with the first word of a two-word type
        listLines.add( "    coord_long VARCHAR(255) NULL," );
        listLines.add( "    data_long VARBINARY NULL," );
        // the strings and dotted names of init_db_forms.sql, rewritten by the former hsqldb.14 (JSON)
        listLines.add( "INSERT INTO forms_action (id_action, name_key, action_url) VALUES (7, 'forms.action.json.download.name', "
                + "'jsp/admin/plugins/forms/export/DoExportFormJson.jsp');" );
        return listLines;
    }

    /**
     * Each rule of each engine, applied alone, leaves the identifiers and the strings that contain a keyword as they are.
     */
    @Test
    public void testNoRuleRenamesAnIdentifierContainingAKeyword( ) throws Exception
    {
        Properties properties = buildProperties( );
        List<String> listLines = identifierLines( );
        List<String> listFailures = new ArrayList<>( );
        int nRules = 0;
        for ( String strDbms : ENGINES )
        {
            String strList = properties.getProperty( "regexp." + strDbms + ".list" );
            assertNotNull( strList, strDbms );
            for ( String strIndex : strList.split( "," ) )
            {
                String strKey = strIndex.trim( );
                if ( strKey.isEmpty( ) )
                {
                    continue;
                }
                SqlRegexpHelper single = singleRule( properties, strDbms, strKey );
                for ( String strLine : listLines )
                {
                    String strOut = single.filter( strLine );
                    if ( !strLine.equals( strOut ) )
                    {
                        listFailures.add( strDbms + "." + strKey + " : [" + strLine + "] -> [" + strOut + "]" );
                    }
                }
                nRules++;
            }
        }
        assertTrue( nRules > 0 );
        assertEquals( List.of( ), listFailures );
    }

    /**
     * The bounded rules still rewrite the types they were written for.
     */
    @Test
    public void testBoundedRulesStillRewriteTheirTypes( ) throws Exception
    {
        SqlRegexpHelper postgresql = helper( "postgresql" );
        assertEquals( "  d timestamp NULL,", postgresql.filter( "  d DATETIME NULL," ) );
        assertEquals( "  d timestamp default NULL,", postgresql.filter( "  d datetime default NULL," ) );
        assertEquals( "  t TEXT NOT NULL,", postgresql.filter( "  t LONGTEXT NOT NULL," ) );
        assertEquals( "  t TEXT,", postgresql.filter( "  t LONG VARCHAR," ) );
        assertEquals( "  b bytea,", postgresql.filter( "  b LONG VARBINARY," ) );
        assertEquals( "  id_x int NOT NULL,", postgresql.filter( "  id_x int(11) NOT NULL," ) );
        assertEquals( "  id_x BIGint NOT NULL,", postgresql.filter( "  id_x BIGINT(20) NOT NULL," ) );
        assertEquals( "  id_x tinyint default 0,", postgresql.filter( "  id_x tinyint(1) default 0," ) );
        assertEquals( "  id_x serial,", postgresql.filter( "  id_x int(11) auto_increment," ) );
        assertEquals( "  id_x serial NOT NULL,", postgresql.filter( "  id_x INT NOT NULL AUTO_INCREMENT," ) );
        assertEquals( "  id_x smallserial,", postgresql.filter( "  id_x smallint auto_increment," ) );
        assertEquals( "  id_x bigserial NOT NULL,", postgresql.filter( "  id_x bigint NOT NULL auto_increment," ) );
        assertEquals( "  s VARCHAR(50) ,", postgresql.filter( "  s VARCHAR(50) COLLATE utf8mb4_unicode_ci," ) );

        SqlRegexpHelper hsqldb = helper( "hsqldb" );
        assertEquals( "  t LONGVARCHAR NULL,", hsqldb.filter( "  t MEDIUMTEXT NULL," ) );
        assertEquals( "  t LONGVARCHAR NULL,", hsqldb.filter( "  t JSON NULL," ) );
        assertEquals( "  t LONGVARCHAR,", hsqldb.filter( "  t json," ) );
        assertEquals( "  t LONGVARCHAR,", hsqldb.filter( "  t LONG VARCHAR," ) );
        assertEquals( "  b LONGVARBINARY,", hsqldb.filter( "  b LONG VARBINARY," ) );
        assertEquals( "  id_x int GENERATED BY DEFAULT AS IDENTITY(START WITH 1),", hsqldb.filter( "  id_x int(11) auto_increment," ) );
        assertEquals( "  id_x SMALLint,", hsqldb.filter( "  id_x SMALLINT(6)," ) );
        // LUT-36242 : a hexadecimal literal after =, upper or lower case, with or without spaces
        assertEquals( "UPDATE core_stylesheet SET source = '3c3f786d6c20' WHERE id_stylesheet = 211;",
                hsqldb.filter( "UPDATE core_stylesheet SET source = 0x3c3f786d6c20 WHERE id_stylesheet = 211;" ) );
        assertEquals( "UPDATE core_stylesheet SET source = '3C3F786D6C20' WHERE id_stylesheet = 211;",
                hsqldb.filter( "UPDATE core_stylesheet SET source = 0x3C3F786D6C20 WHERE id_stylesheet = 211;" ) );
        assertEquals( "update document_type set admin_xsl =  'abCD', content_service_xsl = '3C3F' where code = 'x';",
                hsqldb.filter( "update document_type set admin_xsl =  0xabCD, content_service_xsl = 0x3C3F where code = 'x';" ) );
        assertEquals( "UPDATE workflow_icon SET file_value='89504E47' WHERE id_icon = 1;",
                hsqldb.filter( "UPDATE workflow_icon SET file_value=0x89504E47 WHERE id_icon = 1;" ) );
        assertEquals( "INSERT INTO core_file VALUES (1,'3c3f');", hsqldb.filter( "INSERT INTO core_file VALUES (1,0x3c3f);" ) );
        assertEquals( "INSERT INTO core_physical_file VALUES (125, '3c3f786d6c');",
                hsqldb.filter( "INSERT INTO core_physical_file VALUES (125, 0x3c3f786d6c);" ) );
        assertEquals( "INSERT INTO t VALUES ( 'ABCD' ,  'ef01');", hsqldb.filter( "INSERT INTO t VALUES ( 0xABCD ,  0xef01);" ) );
        // not a hexadecimal literal : left as it is
        assertEquals( "UPDATE t SET x = 0, y = 'a = 0xyz' WHERE z = 0x;", hsqldb.filter( "UPDATE t SET x = 0, y = 'a = 0xyz' WHERE z = 0x;" ) );

        SqlRegexpHelper oracle = helper( "oracle" );
        assertEquals( "  t CLOB,", oracle.filter( "  t LONG VARCHAR," ) );
        assertEquals( "  b BLOB,", oracle.filter( "  b LONG VARBINARY," ) );
    }

    /**
     * LUT-36236 : the create script of appointment-importer keeps its column names on PostgreSQL.
     */
    @Test
    public void testDatetimeColumnsKeepTheirNameOnPostgresql( ) throws Exception
    {
        SqlRegexpHelper postgresql = helper( "postgresql" );
        assertEquals( "    starting_datetime TIMESTAMP NULL,", postgresql.filter( "    starting_datetime TIMESTAMP NULL," ) );
        assertEquals( "    ending_datetime TIMESTAMP NULL,", postgresql.filter( "    ending_datetime TIMESTAMP NULL," ) );
    }
}
